package io.github.dualtube.media;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Request-local candidates. No persisted blacklist and no cross-video or cross-quality samples. */
final class RouteWindow {
    static final int MIN_SEGMENT = 512 * 1024;
    private static final long SAMPLE_TTL = TimeUnit.SECONDS.toNanos(90);
    private final List<Edge> edges = new ArrayList<>();
    private double singleRate;
    private long sampledAt;
    private int pairedSegments;
    // An MP4/WebM index proves range support but is too small to measure throughput.
    private int compareAfter = 2;
    private long backoffStart;
    private long backoffNanos;

    RouteWindow(CdnRoutes routes) {
        for (String url : routes.alternates) edges.add(new Edge(url));
    }

    void single(long bytes, long ms, long now) {
        if (bytes < MIN_SEGMENT) return;
        pairedSegments = 0;
        compareAfter = 8;
        singleRate = ms < 20 ? 0 : (double) bytes / ms;
        sampledAt = now;
        for (Edge edge : edges) edge.compareWith(singleRate, now);
    }

    void paired(Edge edge, long prefix, long foregroundMs, int tail, long helperMs, long now) {
        edge.succeeded(prefix, foregroundMs, tail, helperMs);
        pairedSegments++;
        double combined = (double) (prefix + tail) / Math.max(1, Math.max(foregroundMs, helperMs));
        edge.record(combined, now);
        if (now - sampledAt <= SAMPLE_TTL) edge.compareWith(singleRate, now);
    }

    // Worker responses may arrive after the loader has stopped waiting for the helper.
    synchronized void backoff(long delayMs, long now) {
        long requested = TimeUnit.MILLISECONDS.toNanos(Math.max(15_000, delayMs));
        if (backoffNanos != 0 && backoffNanos - (now - backoffStart) > requested) return;
        backoffStart = now;
        backoffNanos = requested;
    }

    synchronized Edge pick(long now) {
        if (backoffNanos != 0 && now - backoffStart < backoffNanos) return null;
        // Periodically let one ordinary segment measure the link. No extra requests.
        if (pairedSegments >= compareAfter) return null;
        Edge best = null;
        for (Edge edge : edges) {
            if (edge.paused && now - edge.retryAt < 0) continue;
            edge.paused = false;
            // Sample an untried (or recovered) edge with useful bytes, never a separate probe.
            if (edge.ratio == 0) return edge;
            if (best == null || edge.ratio > best.ratio) best = edge;
        }
        return best;
    }

    static long waitMs(long foregroundMs, long prefix, int size, int received) {
        double refill = foregroundMs * ((double) size / prefix);
        // Ignore start-up noise on very short reads. Once we have a sample, do not wait
        // for a silent edge or one whose remaining transfer would take longer than a refill.
        if (foregroundMs >= 120 && (received == 0
                || (size - received) * (double) foregroundMs / received > refill)) return 0;
        return Math.max(35, Math.min(150, (long) (refill / 3)));
    }

    static final class Edge {
        final String url;
        private int failures;
        private long retryAt;
        private boolean paused;
        private double lastRate;
        private double previousRate;
        private long lastAt;
        private long previousAt;
        private double ratio;

        Edge(String url) {
            this.url = url;
        }

        void record(double rate, long now) {
            previousRate = lastRate;
            previousAt = lastAt;
            lastRate = rate;
            lastAt = now;
        }

        // Require two useful transfers on this edge, on either side of the full-size sample.
        void compareWith(double singleRate, long now) {
            if (singleRate == 0 || previousRate == 0 || now - previousAt > SAMPLE_TTL) return;
            if (Math.max(previousRate, lastRate) < singleRate * 1.05) pause(now, 30);
        }

        void failed(long now) {
            pause(now, 15L << Math.min(3, failures++));
        }

        private void pause(long now, long seconds) {
            paused = true;
            previousRate = lastRate = ratio = 0;
            retryAt = now + TimeUnit.SECONDS.toNanos(seconds);
        }

        int share(long length) {
            if (length < MIN_SEGMENT) return 0;
            // Keep the prefix streaming. At most one 1 MiB speculative buffer per active track.
            double fraction = ratio == 0 ? 1.0 / 3 : Math.max(0.125, Math.min(2.0 / 3, ratio));
            return (int) Math.min(1024 * 1024, length * fraction);
        }

        void succeeded(long prefix, long foregroundMs, int tail, long helperMs) {
            failures = 0;
            paused = false;
            double a = (double) prefix / Math.max(1, foregroundMs);
            double b = (double) tail / Math.max(1, helperMs);
            // Both transfers start after the prefix headers. Include the extra connection setup.
            double measured = b / (a + b);
            ratio = ratio == 0 ? measured : 0.6 * ratio + 0.4 * measured;
        }
    }
}
