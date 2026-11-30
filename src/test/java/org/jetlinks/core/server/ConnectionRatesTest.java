package org.jetlinks.core.server;

import org.jetlinks.core.monitor.metrics.RecentRateMeter;
import org.junit.Test;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;

public class ConnectionRatesTest {
    @Test public void firstReadReturnsTheOwnersWindowWithoutWaitingForAnotherRead() {
        var clock = new AtomicLong();
        var meter = new RecentRateMeter(3, clock::get, () -> 10_000 + clock.get() / 1_000_000);
        assertNull(ConnectionRates.from(meter.snapshot(), 0));
        meter.mark(0, 120); meter.mark(1, 40); meter.mark(2, 4);
        clock.set(1_000_000_000L);
        assertEquals(new ConnectionRates(120, 40, 4, 11_000, 1000), ConnectionRates.from(meter.snapshot(), 0));
        assertNull("a recent window must not span a reconnect", ConnectionRates.from(meter.snapshot(), 10_500));
        clock.set(2_000_000_000L);
        assertEquals(0, ConnectionRates.from(meter.snapshot(), 10_500).messages(), 0);
    }

    @Test public void aggregationRequiresCoverageFiniteValuesAndOverlappingEqualDurationWindows() {
        var first = new ConnectionRates(120, 0, 4, 10_000, 1000);
        var second = new ConnectionRates(80, 20, 0, 10_050, 1000);
        assertEquals(new ConnectionRates(200, 20, 4, 10_000, 1000), ConnectionRates.aggregate(List.of(first, second)));
        assertNull(ConnectionRates.aggregate(Arrays.asList(first, null)));
        assertNull(ConnectionRates.aggregate(List.of(first, new ConnectionRates(0, 0, 0, 11_000, 1000))));
        assertNull(ConnectionRates.aggregate(List.of(first, new ConnectionRates(0, 0, 0, 10_000, 5000))));
        assertNull(ConnectionRates.aggregate(List.of(new ConnectionRates(Double.NaN, 0, 0, 10_000, 1000))));
        assertNull(ConnectionRates.aggregate(List.of()));
    }

    @Test public void recorderCallbacksPopulateTheSameRecentWindowAsThePublicConnectionContract() {
        var clock = new AtomicLong();
        var meter = new RecentRateMeter(3, clock::get, () -> 10_000 + clock.get() / 1_000_000);
        var recorder = new ConnectionMetricsRecorder(meter);
        recorder.received(120); recorder.sent(40); recorder.messageReceived();
        assertNull(recorder.getRates());
        clock.set(1_000_000_000L);
        assertEquals(new ConnectionRates(120, 40, 1, 11_000, 1000), recorder.getRates());
        assertEquals(120, recorder.getReadBytes()); assertEquals(1, recorder.getTotalMessages());
        assertThrows(IllegalArgumentException.class, () -> recorder.received(-1));
        assertEquals(120, recorder.getReadBytes());
    }
}
