package io.github.dualtube.media;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static io.github.dualtube.media.CdnRoutesTest.URL;
import static org.junit.Assert.*;

public final class ParallelRangeTest {
    private static final int START = 61_347;
    private static final int LENGTH = 1_900_005;
    private final byte[] video = new byte[2_000_000];
    private final Node origin = new Node(URL);
    private final List<Node> helpers = new ArrayList<>();

    public ParallelRangeTest() {
        new Random(90007).nextBytes(video);
    }

    private class Node implements ParallelRange.Source {
        final String url;
        final List<Long> starts = new ArrayList<>();
        final List<Long> lengths = new ArrayList<>();
        long start;
        long length;
        int at;
        int closes;
        volatile boolean cancelled;
        CountDownLatch firstRead;
        CountDownLatch waitFor;
        String ifRange;

        Node(String url) {
            this.url = url;
        }

        @Override public long open(long position, long size) throws IOException {
            starts.add(position);
            lengths.add(size);
            start = position;
            length = size;
            at = 0;
            return size;
        }

        @Override public String url() { return url; }

        @Override public Map<String, List<String>> headers() {
            Map<String, List<String>> result = new LinkedHashMap<>();
            result.put("ETag", Collections.singletonList("\"video-1\""));
            result.put("Content-Length", Collections.singletonList(Long.toString(length)));
            result.put("Content-Range", Collections.singletonList("bytes " + start + "-"
                    + (start + length - 1) + "/9000000"));
            return result;
        }

        @Override public int read(byte[] data, int offset, int count) throws IOException {
            if (at == 0) {
                if (firstRead != null) firstRead.countDown();
                if (waitFor != null) await(waitFor);
            }
            if (at == length) return -1;
            int n = (int) Math.min(Math.min(length - at, count), 7317);
            System.arraycopy(video, (int) start + at, data, offset, n);
            at += n;
            return n;
        }

        @Override public void close() { closes++; }
        @Override public void cancel() { cancelled = true; }
    }

    private static void await(CountDownLatch latch) throws IOException {
        try {
            if (!latch.await(2, TimeUnit.SECONDS)) throw new IOException("no concurrent read");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new InterruptedIOException();
        }
    }

    private ParallelRange warm(ParallelRange.Factory factory) throws IOException {
        ParallelRange stream = new ParallelRange(factory);
        // The first MP4/WebM index answers the range and validator questions without a probe.
        assertEquals(1024, stream.open(URL, 0, 1024, origin));
        assertArrayEquals(Arrays.copyOf(video, 1024), readAll(stream));
        stream.close();
        assertTrue(helpers.isEmpty());
        return stream;
    }

    private byte[] readAll(ParallelRange stream) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] scratch = new byte[23981];
        assertEquals(0, stream.read(scratch, 3, 0));
        int read;
        while ((read = stream.read(scratch, 7, scratch.length - 9)) != -1) {
            assertTrue("no zero-byte spin", read > 0);
            out.write(scratch, 7, read);
        }
        return out.toByteArray();
    }

    @Test public void noProofOrATinyRequestNeverStartsAnAlternate() throws Exception {
        Node unproven = new Node(URL) {
            @Override public Map<String, List<String>> headers() {
                Map<String, List<String>> values = super.headers();
                values.remove("ETag");
                return values;
            }
        };
        ParallelRange stream = new ParallelRange((url, validator) -> {
            throw new AssertionError("unexpected second request");
        });
        for (Node primary : new Node[]{unproven, unproven, origin, origin}) {
            int length = primary == origin && !origin.starts.isEmpty() ? 80_000 : LENGTH;
            try {
                assertEquals(length, stream.open(URL, START, length, primary));
                assertEquals(length, primary.length);
                assertArrayEquals(Arrays.copyOfRange(video, START, START + length), readAll(stream));
            } finally {
                stream.close();
            }
        }
        assertEquals(2, unproven.starts.size());
        assertEquals(2, origin.starts.size());
    }

    @Test public void changedRangeSupportReopensTheOriginalRequestBeforeReturningAnyBytes() throws Exception {
        ParallelRange stream = warm((url, validator) -> {
            throw new AssertionError("primary no longer supports ranges");
        });
        Node changed = new Node(URL) {
            @Override public Map<String, List<String>> headers() {
                return Collections.emptyMap();
            }
        };
        for (int i = 0; i < 2; i++) {
            try {
                assertEquals(LENGTH, stream.open(URL, START, LENGTH, changed));
                assertArrayEquals(Arrays.copyOfRange(video, START, START + LENGTH), readAll(stream));
            } finally {
                stream.close();
            }
        }
        assertEquals(Arrays.asList((long) START, (long) START, (long) START), changed.starts);
        assertTrue(changed.lengths.get(0) < LENGTH);
        assertEquals(LENGTH, (long) changed.lengths.get(1));
        assertEquals(LENGTH, (long) changed.lengths.get(2));
        assertEquals(3, changed.closes);
    }

    @Test public void onlyMissingBytesAreFetchedAgainOnTimeoutTruncationOrWrongVersion() throws Exception {
        for (String fault : new String[]{"wrong-version", "redirect", "truncated", "timeout", "open-failed"}) {
            helpers.clear();
            origin.starts.clear();
            origin.lengths.clear();
            origin.closes = 0;
            CountDownLatch closed = new CountDownLatch(1);
            ParallelRange stream = warm((url, validator) -> {
                Node helper = new Node(url) {
                    @Override public String url() { return fault.equals("redirect") ? URL : super.url(); }
                    @Override public Map<String, List<String>> headers() {
                        Map<String, List<String>> values = super.headers();
                        if (fault.equals("wrong-version")) values.put("ETag", Collections.singletonList("\"other\""));
                        return values;
                    }
                    @Override public long open(long position, long bytes) throws IOException {
                        long length = super.open(position, bytes);
                        if (fault.equals("open-failed")) throw new IOException("reset");
                        return length;
                    }
                    @Override public int read(byte[] data, int offset, int count) throws IOException {
                        if (fault.equals("truncated") && at > 0) return -1;
                        int n = super.read(data, offset, count);
                        if (n > 0) Arrays.fill(data, offset, offset + n, (byte) 91);
                        return n;
                    }
                    @Override public void close() { super.close(); closed.countDown(); }
                };
                if (fault.equals("timeout")) helper.waitFor = new CountDownLatch(1);
                helpers.add(helper);
                return helper;
            });
            try {
                assertEquals(LENGTH, stream.open(URL, START, LENGTH, origin));
                assertArrayEquals(fault, Arrays.copyOfRange(video, START, START + LENGTH), readAll(stream));
                assertEquals(1, helpers.size());
                Node failed = helpers.get(0);
                assertEquals(3, origin.starts.size());
                assertEquals(START + origin.lengths.get(1), (long) origin.starts.get(2));
                assertEquals(failed.length, (long) origin.lengths.get(2));
                assertEquals(LENGTH, origin.lengths.get(1) + origin.lengths.get(2));
                if (fault.equals("timeout")) assertTrue(failed.cancelled);
                await(closed);
                assertEquals(1, failed.closes);
            } finally {
                stream.close();
            }
            assertEquals(3, origin.closes);
        }
    }

    @Test public void failedAdvertisedNetworkIsSkippedOnLaterSegmentsButNotForNewAnswers() throws Exception {
        ParallelRange stream = warm((url, validator) -> {
            Node helper = new Node(url) {
                @Override public long open(long position, long size) throws IOException {
                    if (helpers.size() == 1) throw new IOException("reset on this edge");
                    return super.open(position, size);
                }
            };
            helpers.add(helper);
            return helper;
        });
        for (int i = 0; i < 2; i++) {
            try {
                stream.open(URL, START, LENGTH, origin);
                assertArrayEquals(Arrays.copyOfRange(video, START, START + LENGTH), readAll(stream));
            } finally {
                stream.close();
            }
        }
        assertEquals(2, helpers.size());
        assertTrue(helpers.get(0).url.contains("sn-zone-d.googlevideo.com"));
        assertTrue(helpers.get(1).url.contains("sn-zone-k.googlevideo.com"));
        String next = URL.replace("id=abc", "id=another").replace("sn-zone-k", "sn-next");
        Node nextOrigin = new Node(next);
        for (int i = 0; i < 2; i++) {
            try {
                stream.open(next, START, LENGTH, nextOrigin);
                assertArrayEquals(Arrays.copyOfRange(video, START, START + LENGTH), readAll(stream));
            } finally {
                stream.close();
            }
            assertEquals(2 + i, helpers.size());
        }
        assertTrue(helpers.get(2).url.contains("sn-zone-d.googlevideo.com"));
        assertTrue(helpers.get(2).url.contains("id=another"));
    }

    @Test public void busyHelpersDoNotQueueOrSplitAnotherTrack() throws Exception {
        CountDownLatch entered = new CountDownLatch(2);
        CountDownLatch closed = new CountDownLatch(2);
        CountDownLatch block = new CountDownLatch(1);
        ParallelRange.Factory assist = (url, validator) -> {
            Node node = new Node(url) {
                @Override public void close() { super.close(); closed.countDown(); }
            };
            node.firstRead = entered;
            node.waitFor = block;
            helpers.add(node);
            return node;
        };
        ParallelRange one = warm(assist);
        ParallelRange two = warm(assist);
        ParallelRange three = warm(assist);
        Node foreground = new Node(URL);
        try {
            one.open(URL, START, LENGTH, new Node(URL));
            two.open(URL, START, LENGTH, new Node(URL));
            await(entered);
            three.open(URL, START, LENGTH, foreground);
            assertEquals(2, helpers.size());
            assertEquals(Collections.singletonList((long) LENGTH), foreground.lengths);
            assertArrayEquals(Arrays.copyOfRange(video, START, START + LENGTH), readAll(three));
        } finally {
            three.close();
            two.close();
            one.close();
            block.countDown();
        }
        await(closed);
        assertTrue(helpers.get(0).cancelled);
        assertTrue(helpers.get(1).cancelled);
    }

    @Test public void interruptCancelsOutstandingTransportWithoutOpeningANewRequest() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        ParallelRange stream = warm((url, validator) -> {
            Node helper = new Node(url) {
                @Override public void close() { super.close(); closed.countDown(); }
            };
            helper.firstRead = entered;
            helper.waitFor = new CountDownLatch(1);
            helpers.add(helper);
            return helper;
        });
        try {
            stream.open(URL, START, LENGTH, origin);
            await(entered);
            Thread.currentThread().interrupt();
            try {
                stream.read(new byte[1], 0, 1);
                fail();
            } catch (InterruptedIOException expected) {
                assertTrue(Thread.currentThread().isInterrupted());
                assertTrue(helpers.get(0).cancelled);
            } finally {
                Thread.interrupted();
            }
            await(closed);
        } finally {
            stream.close();
            stream.close();
        }
        assertEquals(2, origin.starts.size());
        assertEquals(2, origin.closes);
        assertEquals(1, helpers.get(0).closes);
    }

    @Test public void switchingBeforeTheSplitClosesTheOldRequestAndDoesNotReuseItsBytes() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch closed = new CountDownLatch(1);
        ParallelRange stream = warm((url, validator) -> {
            Node helper = new Node(url) {
                @Override public void close() { super.close(); closed.countDown(); }
            };
            helper.firstRead = entered;
            helper.waitFor = new CountDownLatch(1);
            helpers.add(helper);
            return helper;
        });
        try {
            stream.open(URL, START, LENGTH, origin);
            await(entered);
            assertEquals(16, stream.read(new byte[16], 0, 16));
        } finally {
            stream.close();
        }
        await(closed);
        assertTrue(helpers.get(0).cancelled);
        assertEquals(1, helpers.get(0).closes);
        String next = URL.replace("id=abc", "id=fresh");
        Node newOrigin = new Node(next);
        try {
            stream.open(next, 900, 2000, newOrigin);
            assertArrayEquals(Arrays.copyOfRange(video, 900, 2900), readAll(stream));
        } finally {
            stream.close();
        }
        assertEquals(1, helpers.size());
    }

    @Test public void truncatedOrChangedRefillMustNotBeMistakenForTheEndOfTheSegment() throws Exception {
        for (String fault : new String[]{"truncated", "changed"}) {
            helpers.clear();
            ParallelRange stream = warm((url, validator) -> {
                Node helper = new Node(url) {
                    @Override public long open(long point, long size) throws IOException {
                        throw new IOException("offline");
                    }
                };
                helpers.add(helper);
                return helper;
            });
            Node flaky = new Node(URL) {
                @Override public Map<String, List<String>> headers() {
                    Map<String, List<String>> values = super.headers();
                    if (start > START && fault.equals("changed")) {
                        values.put("ETag", Collections.singletonList("\"new-file\""));
                    }
                    return values;
                }
                @Override public int read(byte[] data, int offset, int count) throws IOException {
                    if (start > START && fault.equals("truncated") && at > 0) return -1;
                    return super.read(data, offset, count);
                }
            };
            try {
                stream.open(URL, START, LENGTH, flaky);
                readAll(stream);
                fail("silently accepted " + fault + " refill");
            } catch (IOException expected) {
                assertEquals(2, flaky.starts.size());
                assertEquals(1, helpers.size());
                if (fault.equals("changed")) assertEquals(0, flaky.at);
            } finally {
                stream.close();
            }
            assertEquals(2, flaky.closes);
        }
    }

    @Test public void verifiedSecondNodeCanFillOnlyTheGapLeftByAFailedForegroundRead() throws Exception {
        for (String fault : new String[]{"eof", "timeout", "reset"}) {
            helpers.clear();
            CountDownLatch tailDone = new CountDownLatch(1);
            ParallelRange stream = warm((url, validator) -> {
                Node helper = new Node(url) {
                    @Override public void close() { super.close(); tailDone.countDown(); }
                };
                helper.ifRange = validator;
                helpers.add(helper);
                return helper;
            });
            Node broken = new Node(URL) {
                @Override public int read(byte[] data, int offset, int count) throws IOException {
                    if (at > 0) {
                        await(tailDone);
                        if (fault.equals("eof")) return -1;
                        if (fault.equals("timeout")) throw new java.net.SocketTimeoutException();
                        throw new java.net.SocketException("reset");
                    }
                    return super.read(data, offset, count);
                }
            };
            try {
                stream.open(URL, START, LENGTH, broken);
                assertArrayEquals(fault, Arrays.copyOfRange(video, START, START + LENGTH), readAll(stream));
            } finally {
                stream.close();
            }
            assertEquals(2, helpers.size());
            Node tail = helpers.get(0);
            Node gap = helpers.get(1);
            assertEquals(tail.url, gap.url);
            assertEquals("\"video-1\"", gap.ifRange);
            assertEquals(START + broken.at, gap.start);
            assertEquals(tail.start, gap.start + gap.at);
            assertEquals(LENGTH, broken.at + gap.at + tail.at);
            assertEquals(1, broken.closes);
            assertEquals(1, tail.closes);
            assertEquals(1, gap.closes);
        }
    }

    @Test public void cancellingDuringGapRecoveryAbortsTheActiveCall() throws Exception {
        CountDownLatch ready = new CountDownLatch(1);
        CountDownLatch inGap = new CountDownLatch(1);
        CountDownLatch callAborted = new CountDownLatch(1);
        ParallelRange stream = warm((url, validator) -> {
            boolean gap = !helpers.isEmpty();
            Node other = new Node(url) {
                @Override public void close() { super.close(); ready.countDown(); }
                @Override public int read(byte[] data, int offset, int length) throws IOException {
                    if (!gap) return super.read(data, offset, length);
                    inGap.countDown();
                    // A socket read may ignore thread interruption until the HTTP call is aborted.
                    try {
                        callAborted.await(2, TimeUnit.SECONDS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    }
                    throw new InterruptedIOException();
                }
                @Override public void cancel() { super.cancel(); callAborted.countDown(); }
            };
            helpers.add(other);
            return other;
        });
        Node broken = new Node(URL) {
            @Override public int read(byte[] data, int offset, int count) throws IOException {
                await(ready);
                return -1;
            }
        };
        java.util.concurrent.atomic.AtomicReference<Throwable> problem = new java.util.concurrent.atomic.AtomicReference<>();
        Thread loader = new Thread(() -> {
            try {
                stream.open(URL, START, LENGTH, broken);
                readAll(stream);
                problem.set(new AssertionError("read completed after interruption"));
            } catch (InterruptedIOException expected) {
                if (!Thread.currentThread().isInterrupted()) problem.set(new AssertionError("lost interrupt"));
            } catch (Throwable error) {
                problem.set(error);
            } finally {
                try { stream.close(); } catch (IOException e) { problem.set(e); }
            }
        });
        loader.start();
        try {
            await(inGap);
            loader.interrupt();
            assertTrue("gap call still running", callAborted.await(1, TimeUnit.SECONDS));
        } finally {
            callAborted.countDown();
            loader.join(3000);
        }
        assertFalse(loader.isAlive());
        assertNull(problem.get());
        assertEquals(2, helpers.size());
        assertEquals(1, broken.closes);
    }

    @Test public void failedGapCannotHangOrReleaseBytesFromTheWrongVersion() throws Exception {
        for (String fault : new String[]{"interrupted", "changed", "truncated"}) {
            helpers.clear();
            CountDownLatch ready = new CountDownLatch(1);
            ParallelRange stream = warm((url, validator) -> {
                boolean gap = !helpers.isEmpty();
                Node helper = new Node(url) {
                    @Override public Map<String, List<String>> headers() {
                        Map<String, List<String>> result = super.headers();
                        if (gap && fault.equals("changed")) result.put("ETag", Collections.singletonList("\"v2\""));
                        return result;
                    }
                    @Override public int read(byte[] data, int offset, int count) throws IOException {
                        if (gap && fault.equals("interrupted")) {
                            Thread.currentThread().interrupt();
                            throw new InterruptedIOException();
                        }
                        if (gap && fault.equals("truncated")) return -1;
                        return super.read(data, offset, count);
                    }
                    @Override public void close() { super.close(); ready.countDown(); }
                };
                helpers.add(helper);
                return helper;
            });
            Node broken = new Node(URL) {
                @Override public int read(byte[] data, int offset, int count) throws IOException {
                    await(ready);
                    return -1;
                }
            };
            java.util.concurrent.FutureTask<Integer> read = new java.util.concurrent.FutureTask<>(() -> {
                try {
                    stream.open(URL, START, LENGTH, broken);
                    return stream.read(new byte[10], 0, 10);
                } finally {
                    stream.close();
                }
            });
            Thread loader = new Thread(read);
            loader.start();
            try {
                fail("unexpected data: " + read.get(2, TimeUnit.SECONDS));
            } catch (java.util.concurrent.ExecutionException expected) {
                assertTrue(expected.getCause() instanceof IOException);
                assertEquals(2, helpers.size());
                assertEquals(0, helpers.get(1).at);
            } finally {
                read.cancel(true);
                loader.join(3000);
            }
        }
    }

    @Test public void obeyBackoffWithoutCyclingThroughOtherAdvertisedEdges() throws Exception {
        ParallelRange stream = warm((url, validator) -> {
            Node helper = new Node(url) {
                @Override public long open(long position, long size) throws IOException {
                    throw new ParallelRange.Backoff(75_000);
                }
            };
            helpers.add(helper);
            return helper;
        });
        for (int i = 0; i < 2; i++) {
            try {
                stream.open(URL, START, LENGTH, origin);
                assertArrayEquals(Arrays.copyOfRange(video, START, START + LENGTH), readAll(stream));
            } finally {
                stream.close();
            }
        }
        assertEquals(1, helpers.size());
        assertEquals(LENGTH, origin.length);
    }

    @Test public void aFailedAlternateIsNotReusedWhenBothPathsBroke() throws Exception {
        for (boolean inGap : new boolean[]{false, true}) {
            helpers.clear();
            CountDownLatch tailFinished = new CountDownLatch(1);
            ParallelRange stream = warm((url, validator) -> {
                boolean failHere = helpers.size() == (inGap ? 1 : 0);
                Node helper = new Node(url) {
                    @Override public int read(byte[] data, int offset, int count) throws IOException {
                        if (failHere) throw new java.net.SocketException("connection reset");
                        return super.read(data, offset, count);
                    }
                    @Override public void close() { super.close(); tailFinished.countDown(); }
                };
                helpers.add(helper);
                return helper;
            });
            Node broken = new Node(URL) {
                @Override public int read(byte[] data, int offset, int count) throws IOException {
                    await(tailFinished);
                    return -1;
                }
            };
            try {
                stream.open(URL, START, LENGTH, broken);
                readAll(stream);
                fail("both nodes have failed");
            } catch (IOException expected) {
                assertEquals(inGap ? 2 : 1, helpers.size());
            } finally {
                stream.close();
            }
            int next = helpers.size();
            try {
                stream.open(URL, START, LENGTH, origin);
                assertArrayEquals(Arrays.copyOfRange(video, START, START + LENGTH), readAll(stream));
                assertEquals(next + 1, helpers.size());
                assertNotEquals("failed edge still selected, gap=" + inGap, helpers.get(0).url, helpers.get(next).url);
            } finally {
                stream.close();
            }
        }
    }

    @Test public void backoffAlsoSurvivesABrokenPrefixOrAnOverloadedGap() throws Exception {
        for (boolean inGap : new boolean[]{false, true}) {
            helpers.clear();
            CountDownLatch done = new CountDownLatch(1);
            ParallelRange stream = warm((url, validator) -> {
                boolean reject = !inGap || !helpers.isEmpty();
                Node node = new Node(url) {
                    @Override public long open(long position, long size) throws IOException {
                        if (reject) throw new ParallelRange.Backoff(75_000);
                        return super.open(position, size);
                    }
                    @Override public void close() { super.close(); done.countDown(); }
                };
                helpers.add(node);
                return node;
            });
            Node broken = new Node(URL) {
                @Override public int read(byte[] data, int offset, int count) throws IOException {
                    await(done);
                    return -1;
                }
            };
            try {
                stream.open(URL, START, LENGTH, broken);
                readAll(stream);
                fail("neither node can finish this range");
            } catch (IOException expected) {
                assertEquals(inGap ? 2 : 1, helpers.size());
            } finally {
                stream.close();
            }
            try {
                stream.open(URL, START, LENGTH, origin);
                assertArrayEquals(Arrays.copyOfRange(video, START, START + LENGTH), readAll(stream));
                assertEquals("no more helpers during Retry-After", inGap ? 2 : 1, helpers.size());
            } finally {
                stream.close();
            }
        }
    }

    @Test public void streamsThePrefixWhileAnotherNodeReadsTheTailInOrder() throws Exception {
        CountDownLatch primaryReading = new CountDownLatch(1);
        CountDownLatch secondaryReading = new CountDownLatch(1);
        ParallelRange stream = warm((url, validator) -> {
            Node helper = new Node(url);
            helper.firstRead = secondaryReading;
            helper.waitFor = primaryReading;
            helper.ifRange = validator;
            helpers.add(helper);
            return helper;
        });
        origin.firstRead = primaryReading;
        origin.waitFor = secondaryReading;
        try {
            assertEquals(LENGTH, stream.open(URL, START, LENGTH, origin));
            assertArrayEquals(Arrays.copyOfRange(video, START, START + LENGTH), readAll(stream));
            assertEquals(1, helpers.size());
            Node other = helpers.get(0);
            assertTrue(other.url.startsWith("https://r7---sn-zone-d.googlevideo.com/"));
            assertEquals("\"video-1\"", other.ifRange);
            assertEquals(START, origin.start);
            assertTrue(other.at > 0);
            assertEquals(origin.start + origin.at, other.start);
            assertEquals(LENGTH, origin.at + other.at);
            assertEquals(1, other.closes);
            assertEquals(2, origin.starts.size());
        } finally {
            stream.close();
        }
        assertEquals(2, origin.closes);
    }
}
