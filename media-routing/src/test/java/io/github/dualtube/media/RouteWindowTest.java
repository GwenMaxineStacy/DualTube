package io.github.dualtube.media;

import org.junit.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public final class RouteWindowTest {
    private final RouteWindow routes = new RouteWindow(CdnRoutes.parse(CdnRoutesTest.URL));
    private final long now = -TimeUnit.DAYS.toNanos(10);

    @Test public void failoverIsBoundedAndAutomaticallyRetestsRecoveredPaths() {
        RouteWindow.Edge first = routes.pick(now);
        first.failed(now);
        RouteWindow.Edge second = routes.pick(now);
        assertNotSame(first, second);
        second.failed(now);
        assertNull(routes.pick(now + TimeUnit.SECONDS.toNanos(14)));
        long after = now + TimeUnit.SECONDS.toNanos(15);
        assertSame(first, routes.pick(after));
        first.failed(after);
        second.failed(after);
        assertNull(routes.pick(after + TimeUnit.SECONDS.toNanos(29)));
        first.succeeded(400_000, 200, 200_000, 100);
        assertSame(first, routes.pick(after));
        first.failed(after);
        assertSame(first, routes.pick(after + TimeUnit.SECONDS.toNanos(15)));
    }

    @Test public void waitOnlyIfTheHelperCanReasonablyBeatARefill() {
        // A warm, almost complete helper should keep its chance even on a fast connection.
        assertEquals(35, RouteWindow.waitMs(40, 512_000, 256_000, 230_000));
        assertEquals(100, RouteWindow.waitMs(300, 512_000, 512_000, 490_000));
        // After the primary has already streamed for hundreds of ms, a trickle is not worth waiting for.
        assertEquals(0, RouteWindow.waitMs(300, 512_000, 512_000, 65_536));
        assertEquals(0, RouteWindow.waitMs(600, 512_000, 512_000, 0));
        assertEquals(150, RouteWindow.waitMs(3000, 512_000, 512_000, 511_999));
    }

    @Test public void stopPayingForTwoRequestsWhenTheWholeLinkSharesOneBottleneck() {
        RouteWindow shared = new RouteWindow(CdnRoutes.parse(CdnRoutesTest.URL.replace("%2Csn-zone-k", "")));
        long second = TimeUnit.SECONDS.toNanos(1);
        RouteWindow.Edge edge = shared.pick(now);
        shared.single(1_200_000, 600, now);
        shared.paired(edge, 800_000, 610, 400_000, 580, now + second);
        assertSame("one noisy measurement cannot disable parallelism", edge, shared.pick(now + second));
        shared.paired(edge, 800_000, 630, 400_000, 605, now + 2 * second);
        assertNull("two paths with a shared bottleneck", shared.pick(now + 3 * second));
        assertSame("temporary suppression expires", edge, shared.pick(now + 33 * second));

        RouteWindow independent = new RouteWindow(CdnRoutes.parse(CdnRoutesTest.URL.replace("%2Csn-zone-k", "")));
        edge = independent.pick(now);
        independent.single(1_200_000, 600, now);
        for (int i = 1; i <= 5; i++) {
            independent.paired(edge, 800_000, 400, 400_000, 209, now + i * second);
            assertSame("both paths contribute", edge, independent.pick(now + i * second));
        }
    }

    @Test public void aTinyIndexCannotDelayTheFirstUsefulComparisonForEightSegments() {
        RouteWindow shared = new RouteWindow(CdnRoutes.parse(CdnRoutesTest.URL.replace("%2Csn-zone-k", "")));
        long second = TimeUnit.SECONDS.toNanos(1);
        shared.single(1024, 1, now);
        RouteWindow.Edge edge = shared.pick(now);
        for (int i = 0; i < 2; i++) {
            assertSame(edge, shared.pick(now + i * second));
            shared.paired(edge, 800_000, 605, 400_000, 580, now + i * second);
        }
        assertNull("measure an ordinary full segment", shared.pick(now + 2 * second));
        shared.single(1_200_000, 600, now + 3 * second);
        assertNull("compare both recent pairs to that single", shared.pick(now + 4 * second));
        assertSame(edge, shared.pick(now + 34 * second));

        RouteWindow fast = new RouteWindow(CdnRoutes.parse(CdnRoutesTest.URL.replace("%2Csn-zone-k", "")));
        RouteWindow.Edge faster = fast.pick(now);
        fast.paired(faster, 800_000, 405, 400_000, 270, now);
        fast.paired(faster, 650_000, 320, 550_000, 295, now + second);
        assertNull(fast.pick(now + 2 * second));
        fast.single(1_200_000, 600, now + 3 * second);
        assertSame(faster, fast.pick(now + 4 * second));
    }

    @Test public void stalePairsAndDifferentEdgesCannotSuspendAFreshRoute() {
        long second = TimeUnit.SECONDS.toNanos(1);
        RouteWindow.Edge one = routes.pick(now);
        routes.paired(one, 800_000, 605, 400_000, 580, now);
        RouteWindow.Edge two = routes.pick(now + second);
        assertNotSame(one, two);
        routes.paired(two, 800_000, 605, 400_000, 580, now + second);
        routes.single(1_200_000, 600, now + 2 * second);
        assertNotNull("one slow segment per edge is inconclusive", routes.pick(now + 3 * second));
        routes.paired(one, 800_000, 605, 400_000, 580, now + 99 * second);
        routes.paired(two, 800_000, 605, 400_000, 580, now + 100 * second);
        routes.single(1_200_000, 600, now + 101 * second);
        assertNotNull("expired measurements do not count", routes.pick(now + 102 * second));
    }

    @Test public void aFastSingleSegmentDoesNotLockOutParallelismAfterASample() {
        // After the first full-size sample, recheck every eight successful pairs.
        routes.single(1_200_000, 3, now);
        for (int i = 0; i < 8; i++) {
            RouteWindow.Edge edge = routes.pick(now);
            assertNotNull(edge);
            routes.paired(edge, 800_000, 400, 400_000, 209, now);
        }
        assertNull(routes.pick(now));
        routes.single(1_200_000, 3, now);
        assertNotNull(routes.pick(now));
    }

    @Test public void compareThroughputNotCompletionOrderAndFavorTheFasterEdge() {
        int segment = 1_800_000;
        RouteWindow.Edge one = routes.pick(now);
        int initial = one.share(segment);
        assertEquals(segment / 3, initial);
        // This edge finished first, but it also had much less work. It should receive less.
        one.succeeded(1_200_000, 550, 100_000, 400);
        assertTrue(one.share(segment) < initial);
        RouteWindow.Edge two = routes.pick(now);
        assertNotSame(one, two);
        two.succeeded(1_200_000, 550, 600_000, 100);
        assertSame(two, routes.pick(now));
        assertTrue(two.share(segment) > initial);
        assertTrue(two.share(segment) <= segment * 2 / 3);
        assertTrue(two.share(99_000_000L) <= 1024 * 1024);
        assertEquals(0, two.share(120_000));
        // A better path doesn't stay preferred after the bottleneck changes.
        for (int i = 0; i < 8; i++) {
            two.succeeded(1_200_000, 100, 200_000, 900);
            one.succeeded(1_200_000, 550, 500_000, 100);
        }
        assertSame(one, routes.pick(now));
    }
}
