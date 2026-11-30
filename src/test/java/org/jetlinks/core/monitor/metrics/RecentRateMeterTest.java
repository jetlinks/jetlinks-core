package org.jetlinks.core.monitor.metrics;

import org.junit.Test;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;
import static org.junit.Assert.*;

public class RecentRateMeterTest {
    @Test public void completedWindowIsAvailableOnTheFirstReadAndReadersDoNotResetIt() {
        var clock = new AtomicLong();
        var meter = new RecentRateMeter(3, clock::get, () -> 10_000 + clock.get() / 1_000_000);
        meter.mark(0, 120); meter.mark(1, 40); meter.mark(2, 4);
        assertFalse(meter.snapshot().ready());
        clock.set(1_000_000_000L);
        var first = meter.snapshot();
        assertTrue(first.ready()); assertEquals(List.of(120D, 40D, 4D), first.rates());
        assertEquals(1000, first.windowMillis()); assertEquals(11_000, first.sampleTime());
        assertEquals(first, meter.snapshot());
        clock.set(2_000_000_000L);
        assertEquals(List.of(0D, 0D, 0D), meter.snapshot().rates());
    }

    @Test public void batchedConcurrentEventsAndDelayedWritersStayWithinTheirBucketGeneration() {
        var clock = new AtomicLong();
        var meter = new RecentRateMeter(2, clock::get, () -> 10_000);
        IntStream.range(0, 20_000).parallel().forEach(i -> { meter.mark(0, 12); meter.mark(1, 1); });
        clock.set(1_000_000_000L);
        assertEquals(List.of(240_000D, 20_000D), meter.snapshot().rates());
        clock.set(2_000_000_000L); meter.mark(0, 7);
        meter.mark(0, 999, 0);
        clock.set(2_100_000_000L);
        assertEquals(List.of(7D, 0D), meter.snapshot().rates());
    }

    @Test public void invalidIncrementsAreRejectedAndSnapshotsAreImmutable() {
        var meter = new RecentRateMeter(1);
        assertThrows(IllegalArgumentException.class, () -> meter.mark(0, -1));
        assertThrows(IllegalArgumentException.class, () -> meter.mark(1, 1));
        assertThrows(IllegalArgumentException.class, () -> new RecentRateMeter(0));
        assertThrows(UnsupportedOperationException.class, () -> meter.snapshot().rates().set(0, 5D));
    }

    @Test public void overflowedWindowsRemainUnknownUntilTheirSamplesExpire() {
        var clock = new AtomicLong();
        var meter = new RecentRateMeter(1, clock::get, () -> 10_000);
        meter.mark(0, Long.MAX_VALUE);
        meter.mark(0, 1);
        clock.set(1_000_000_000L);
        assertFalse(meter.snapshot().ready());
        clock.set(2_000_000_000L);
        assertTrue(meter.snapshot().ready());
        assertEquals(List.of(0D), meter.snapshot().rates());
    }
}
