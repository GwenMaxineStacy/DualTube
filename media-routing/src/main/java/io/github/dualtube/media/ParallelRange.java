package io.github.dualtube.media;

import java.io.EOFException;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** One instance per DASH track. The player's existing data source owns the foreground request. */
public final class ParallelRange {
    public interface Source {
        long open(long position, long length) throws IOException;
        String url();
        Map<String, List<String>> headers();
        int read(byte[] data, int offset, int length) throws IOException;
        void close() throws IOException;
        void cancel();
    }

    /** The server asked clients to wait before attempting another optional request. */
    public static final class Backoff extends IOException {
        public final long delayMs;

        public Backoff(long delayMs) {
            super("Alternate DASH requests temporarily suspended");
            this.delayMs = delayMs;
        }
    }

    public interface Factory {
        Source create(String url, String validator);
    }

    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(0, 2, 15, TimeUnit.SECONDS,
            new SynchronousQueue<>(), r -> {
                Thread thread = new Thread(r, "DASH-CDN");
                thread.setDaemon(true);
                return thread;
            });

    private final Factory factory;
    private Source primary;
    private String routeUrl;
    private CdnRoutes routes;
    private boolean rangeSupported;
    private long singleStart;
    private long singleSize;
    private RouteWindow window;
    private long remaining;
    private Split split;
    private byte[] tail;
    private int at;

    public ParallelRange(Factory factory) {
        this.factory = factory;
    }

    public long open(String url, long position, long length, Source source) throws IOException {
        checkInterrupted();
        primary = source;
        if (url == null || !url.equals(routeUrl)) {
            routeUrl = url;
            routes = CdnRoutes.parse(url);
            rangeSupported = false;
            window = routes == null ? null : new RouteWindow(routes);
        }
        if (routes == null || length <= 0 || position < 0 || position > routes.total - length) {
            return source.open(position, length);
        }
        RouteWindow.Edge edge = rangeSupported && length >= RouteWindow.MIN_SEGMENT && WORKERS.getActiveCount() < 2
                ? window.pick(System.nanoTime()) : null;
        int size = edge == null ? 0 : edge.share(length);
        remaining = length - size;
        long opened = source.open(position, remaining);
        checkInterrupted();
        String validator = RangeProof.forPart(source.headers(), position, remaining, routes.total);
        rangeSupported = validator != null && opened == remaining && url.equals(source.url());
        if (size == 0) {
            if (rangeSupported && length >= RouteWindow.MIN_SEGMENT) {
                singleStart = System.nanoTime();
                singleSize = length;
            }
            return opened;
        }
        if (!rangeSupported) {
            reopen();
            return source.open(position, length);
        }

        String alternate = edge.url;
        Source other = factory.create(alternate, validator);
        Split job = new Split(window, edge, other, position + remaining, remaining, size, validator, routes.total);
        split = job;
        try {
            job.pending = WORKERS.submit(job::download);
        } catch (RejectedExecutionException busy) {
            // A different track just occupied the last worker. Finish the range on the primary.
        }
        return length;
    }

    private static void requireRange(Source source, String url, long start, long size, String validator,
            long total) throws IOException {
        checkInterrupted();
        if (source.open(start, size) != size || !url.equals(source.url())
                || !validator.equals(RangeProof.forPart(source.headers(), start, size, total))) {
            throw new IOException("DASH range or validator changed");
        }
    }

    public int read(byte[] data, int offset, int length) throws IOException {
        if (length == 0) return 0;
        if (split == null) {
            int n = primary.read(data, offset, length);
            if (n > 0 && singleSize != 0) remaining -= n;
            if (singleSize != 0 && remaining == 0) {
                long now = System.nanoTime();
                window.single(singleSize, TimeUnit.NANOSECONDS.toMillis(now - singleStart), now);
                singleSize = 0;
            }
            return n;
        }
        try {
            checkInterrupted();
            return readSplit(data, offset, length);
        } catch (IOException e) {
            if (split.gap != null && !Thread.currentThread().isInterrupted()) {
                split.edge.failed(System.nanoTime());
            }
            split.cancel();
            throw e;
        }
    }

    /** True for verified gap and tail bytes that did not pass through the player's own meter. */
    public boolean readingAlternate() {
        return tail != null;
    }

    private int readRequired(byte[] data, int offset, int length) throws IOException {
        if (remaining == 0) return -1;
        int limit = (int) Math.min(length, remaining);
        int count = split.gap == null ? primary.read(data, offset, limit) : split.gap.read(data, offset, limit);
        if (count <= 0) throw new EOFException("Incomplete DASH range");
        remaining -= count;
        return count;
    }

    private int readSplit(byte[] data, int offset, int length) throws IOException {
        if (split.refilling) return readRequired(data, offset, length);
        if (remaining > 0) {
            try {
                return readRequired(data, offset, length);
            } catch (IOException failure) {
                // One chance to bridge a broken prefix using the already verified second edge.
                // Do not replay HTTP status errors or switch paths during cancellation.
                if (split.gap != null || !recoverable(failure)) throw failure;
                checkInterrupted();
                tail = split.result(split.elapsedMs());
                if (tail == null) throw failure;
                checkInterrupted();
                split.gap = new Gap(factory.create(split.edge.url, split.validator), split, remaining);
                return readRequired(data, offset, length);
            }
        }
        if (tail == null) {
            long foregroundMs = split.elapsedMs();
            tail = split.result(foregroundMs);
            if (tail == null) {
                // No unverified helper byte has been returned. Reopen only the missing suffix.
                split.cancel();
                checkInterrupted();
                reopen();
                requireRange(primary, routeUrl, split.start, split.size, split.validator, split.total);
                split.refilling = true;
                remaining = split.size;
                return readRequired(data, offset, length);
            }
            window.paired(split.edge, split.prefix, foregroundMs, split.size, split.helperMs, System.nanoTime());
        }
        if (at == tail.length) return -1;
        int count = Math.min(length, tail.length - at);
        System.arraycopy(tail, at, data, offset, count);
        at += count;
        return count;
    }

    private static boolean recoverable(IOException failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < 8; depth++, cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof EOFException
                    || cause instanceof SocketException) return true;
            if (cause instanceof InterruptedIOException) return false;
        }
        return false;
    }

    private void reopen() throws IOException {
        Source previous = primary;
        primary = null;
        previous.close();
        checkInterrupted();
        primary = previous;
    }

    private static void checkInterrupted() throws InterruptedIOException {
        if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
    }

    public void close() throws IOException {
        if (split != null) split.cancel();
        split = null;
        tail = null;
        singleSize = 0;
        at = 0;
        Source opened = primary;
        primary = null;
        if (opened != null) opened.close();
    }

    private static final class Split {
        final RouteWindow window;
        final RouteWindow.Edge edge;
        final Source other;
        final long began = System.nanoTime();
        final long start;
        final long prefix;
        long helperMs;
        volatile int received;
        final int size;
        final String validator;
        final long total;
        Future<byte[]> pending;
        boolean refilling;
        Gap gap;

        Split(RouteWindow window, RouteWindow.Edge edge, Source other, long start, long prefix,
                int size, String validator, long total) {
            this.window = window;
            this.prefix = prefix;
            this.edge = edge;
            this.other = other;
            this.start = start;
            this.size = size;
            this.validator = validator;
            this.total = total;
        }

        void openAlternate(Source source, long position, long length) throws IOException {
            try {
                requireRange(source, edge.url, position, length, validator, total);
            } catch (Backoff pause) {
                window.backoff(pause.delayMs, System.nanoTime());
                throw pause;
            }
        }

        byte[] download() throws IOException {
            try {
                openAlternate(other, start, size);
                byte[] data = new byte[size];
                while (received < size) {
                    checkInterrupted();
                    int n = other.read(data, received, size - received);
                    if (n <= 0) throw new EOFException();
                    received += n;
                }
                helperMs = elapsedMs();
                return data;
            } finally {
                other.close();
            }
        }

        long elapsedMs() {
            return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - began);
        }

        byte[] result(long foregroundMs) throws IOException {
            if (pending == null) return null;
            try {
                return pending.get(RouteWindow.waitMs(foregroundMs, prefix, size, received), TimeUnit.MILLISECONDS);
            } catch (InterruptedException | CancellationException interrupted) {
                cancel();
                Thread.currentThread().interrupt();
                throw new InterruptedIOException();
            } catch (ExecutionException | TimeoutException unavailable) {
                // Charge a failed tail even when the foreground is itself unable to refill it.
                if (!Thread.currentThread().isInterrupted()) edge.failed(System.nanoTime());
                return null;
            }
        }

        void cancel() {
            if (pending != null && pending.cancel(true)) other.cancel();
            if (gap != null) gap.cancel();
        }
    }

    /** A short, bounded pipe lets the loader interrupt a gap read even inside blocking socket I/O. */
    private static final class Gap {
        private static final int BLOCK = 32 * 1024;
        private final ArrayBlockingQueue<byte[]> ready = new ArrayBlockingQueue<>(2);
        private final Source source;
        private final Future<?> work;
        private byte[] current;
        private int offset;
        private IOException failure;

        Gap(Source source, Split split, long missing) throws IOException {
            this.source = source;
            try {
                work = WORKERS.submit(() -> {
                    try {
                        ready.put(fill(split, missing));
                    } catch (IOException | RuntimeException | InterruptedException e) {
                        failure = new IOException("Alternate DASH gap failed", e);
                        // An interrupted producer cannot use put(). Never leave the loader
                        // waiting for bytes that will no longer be produced.
                        ready.clear();
                        ready.offer(new byte[0]);
                    }
                });
            } catch (RejectedExecutionException busy) {
                throw new IOException("DASH helpers busy", busy);
            }
        }

        // Return the last block only after closing the socket. Otherwise a fast consumer can
        // finish and cancel this task between the last queue handoff and resource release.
        private byte[] fill(Split split, long missing) throws IOException, InterruptedException {
            try {
                split.openAlternate(source, split.start - missing, missing);
                long left = missing;
                while (true) {
                    byte[] block = new byte[(int) Math.min(BLOCK, left)];
                    int at = 0;
                    while (at < block.length) {
                        checkInterrupted();
                        int n = source.read(block, at, block.length - at);
                        if (n <= 0) throw new EOFException("Incomplete DASH gap");
                        at += n;
                    }
                    left -= block.length;
                    if (left == 0) return block;
                    ready.put(block);
                }
            } finally {
                source.close();
            }
        }

        int read(byte[] data, int off, int length) throws IOException {
            if (current == null || offset == current.length) {
                try {
                    current = ready.take();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new InterruptedIOException();
                }
                if (current.length == 0) throw failure;
                offset = 0;
            }
            int count = Math.min(length, current.length - offset);
            System.arraycopy(current, offset, data, off, count);
            offset += count;
            return count;
        }

        void cancel() {
            if (work.cancel(true)) source.cancel();
        }
    }
}
