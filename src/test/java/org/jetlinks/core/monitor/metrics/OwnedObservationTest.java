package org.jetlinks.core.monitor.metrics;

import org.jetlinks.core.annotation.metric.Gauge;
import org.junit.Test;
import java.io.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.jetlinks.core.device.session.DeviceConnectionInfo;
import org.jetlinks.core.message.codec.EncodedMessage;
import org.jetlinks.core.server.ClientConnection;
import org.jetlinks.core.server.ConnectionMetrics;
import org.jetlinks.core.server.ConnectionMetricsInfo;
import org.jetlinks.core.server.ConnectionMetricsRecorder;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;
import static org.junit.Assert.*;

public class OwnedObservationTest {
    public interface View { @Gauge long getValue(); }

    public static class LazyOwner implements View, ObjectMetricsSource {
        final long identity = ObjectMetrics.newInstanceId();
        int references, reads;
        @Override public long getValue() { reads++; return 7; }
        @Override public ObjectMetrics<?> observation() {
            references++;
            return new ObjectMetrics<>(View.class, this, identity);
        }
    }

    @Test public void lazyBindingsCreateReferencesOnlyWhenReadAndKeepTheOwnerIdentity() {
        var parent = new ObjectMetrics<>(View.class, () -> 0);
        var owner = new LazyOwner();
        var registration = parent.observeSource("parser", owner);
        assertEquals(0, owner.references);
        var schema = parent.sample("connection", List.of(), true).observations().get("parser");
        assertEquals(1, owner.references);
        assertEquals(0, owner.reads);
        var value = parent.sample("connection", List.of("parser.value")).observations().get("parser");
        assertEquals(2, owner.references);
        assertEquals(1, owner.reads);
        assertEquals(schema.instanceId(), value.instanceId());
        assertEquals(7L, value.values().get("value").value());
        registration.dispose();
        assertTrue(parent.sample("connection").observations().isEmpty());
        assertEquals(2, owner.references);
        assertEquals(7L, owner.observation().sample("parser").values().get("value").value());
    }

    @Test public void unavailableOrCyclicLazySourcesDoNotTurnUnknownChildrenIntoZeroReadings() {
        var parent = new ObjectMetrics<>(View.class, () -> 0);
        parent.observeSource("missing", () -> null);
        parent.observeSource("failed", () -> { throw new IllegalStateException("temporarily unavailable"); });
        parent.observeSource("cycle", () -> parent);
        assertTrue(parent.sample("connection").observations().isEmpty());
        parent.dispose();
    }

    @Test public void closedViewsKeepTheirSharedDefinitionWithoutReadingTheReleasedOwner() {
        AtomicInteger reads = new AtomicInteger();
        var view = new ObjectMetrics<>(View.class, () -> { reads.incrementAndGet(); return 7; });
        var definition = view.getDefinition();
        assertEquals(7L, view.sample("owner").values().get("value").value());
        view.dispose();
        var closed = view.sample("owner", null, true);
        assertFalse(closed.values().get("value").available());
        assertNull(closed.values().get("value").value());
        assertEquals(1, reads.get());
        assertSame(definition, view.getDefinition());
        assertNotNull(closed.metadata());
    }

    @Test public void concurrentBindingReadsAndCloseDoNotReviveOldOwnersOrInvalidateReplacementHandles() throws Exception {
        var parent = new ObjectMetrics<>(View.class, () -> 0);
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var writing = pool.submit(() -> {
                for (int i = 0; i < 500; i++) {
                    final long value = i;
                    var old = parent.observe("parser", View.class, () -> value);
                    var current = parent.observe("parser", View.class, () -> value + 1);
                    old.dispose();
                    assertTrue(old.isDisposed());
                    assertFalse(current.isDisposed());
                    current.dispose();
                }
                parent.dispose();
            });
            var reading = pool.submit(() -> {
                for (int i = 0; i < 1000; i++) parent.sample("connection", List.of("parser.value"));
            });
            writing.get(10, java.util.concurrent.TimeUnit.SECONDS);
            reading.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(parent.isDisposed());
            assertTrue(parent.sample("connection").observations().isEmpty());
            assertFalse(parent.sample("connection").values().get("value").available());
        } finally { pool.shutdownNow(); parent.dispose(); }
    }

    @Test public void legacyConnectionReadsDoNotSampleAndExplicitReadsExportOnlyAProjectedSnapshot() {
        AtomicInteger reads = new AtomicInteger();
        AtomicInteger lookups = new AtomicInteger();
        ClientConnection connection = new ClientConnection() {
            final ObjectMetrics<View> view = new ObjectMetrics<>(View.class, () -> {
                reads.incrementAndGet(); return 123;
            });
            @Override public java.net.InetSocketAddress address() { return null; }
            @Override public Mono<Void> sendMessage(EncodedMessage message) { return Mono.empty(); }
            @Override public Flux<EncodedMessage> receiveMessage() { return Flux.empty(); }
            @Override public void disconnect() { }
            @Override public boolean isAlive() { return true; }
            @Override public ObjectMetrics<?> observation() { lookups.incrementAndGet(); return view; }
        };
        assertNull(DeviceConnectionInfo.of(connection).getMetrics());
        assertEquals(0, lookups.get());
        var metrics = DeviceConnectionInfo.of(connection, List.of(), true).getMetrics();
        assertFalse(metrics.isAvailable());
        var schema = metrics.getObservation();
        assertEquals(0, reads.get());
        assertNotNull(schema.metadata());
        var value = DeviceConnectionInfo.of(connection, List.of("value"), false).getMetrics().getObservation();
        assertEquals(1, reads.get());
        assertEquals(schema.instanceId(), value.instanceId());
        assertEquals(123L, value.values().get("value").value());
        assertNull(value.metadata());
    }

    @Test public void attachingObservationDoesNotMutateACachedConnectionSnapshot() {
        var cached = new ConnectionMetricsInfo(10, 20, 1, 2, 3, 0, 0);
        var view = new ObjectMetrics<>(View.class, () -> 7);
        ClientConnection connection = new ClientConnection() {
            @Override public java.net.InetSocketAddress address() { return null; }
            @Override public Mono<Void> sendMessage(EncodedMessage message) { return Mono.empty(); }
            @Override public Flux<EncodedMessage> receiveMessage() { return Flux.empty(); }
            @Override public void disconnect() { }
            @Override public boolean isAlive() { return true; }
            @Override public ConnectionMetrics metrics() {
                return new ConnectionMetricsRecorder() {
                    @Override public ConnectionMetricsInfo toInfo() { return cached; }
                };
            }
            @Override public ObjectMetrics<?> observation() { return view; }
        };
        var observed = DeviceConnectionInfo.of(connection, List.of("value"), false).getMetrics();
        assertNotSame(cached, observed);
        assertTrue(observed.isAvailable());
        assertEquals(10, observed.getReadBytes());
        assertEquals(7L, observed.getObservation().values().get("value").value());
        assertNull(cached.getObservation());
        var ordinary = DeviceConnectionInfo.of(connection).getMetrics();
        assertSame(cached, ordinary);
        assertNull(ordinary.getObservation());
    }
    @Test public void rebindingTheSameViewDoesNotLetAnOldHandleDetachTheNewBinding() {
        var parent = new ObjectMetrics<>(View.class, () -> 0);
        var child = new ObjectMetrics<>(View.class, () -> 7);
        var old = parent.observe("parser", child);
        var replacement = parent.observe("parser", child);
        old.dispose();
        assertTrue(old.isDisposed());
        assertFalse(replacement.isDisposed());
        assertEquals(child.sample("parser").instanceId(), parent.sample("connection").observations().get("parser").instanceId());
        replacement.dispose();
        assertTrue(parent.sample("connection").observations().isEmpty());
        assertFalse(child.isDisposed());
    }
    @Test public void projectionAndSerializationKeepOnlySnapshotValuesAndIdentity() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        var parent = new ObjectMetrics<>(View.class, () -> { reads.incrementAndGet(); return 1; });
        var child = new ObjectMetrics<>(View.class, () -> { reads.incrementAndGet(); return 9; });
        parent.observe("parser", child);
        var schema = parent.sample("connection", List.of(), true);
        assertEquals(0, reads.get());
        assertNotNull(schema.observations().get("parser").metadata());
        var selected = parent.sample("connection", List.of("parser.value"));
        assertEquals(1, reads.get());
        assertTrue(selected.values().isEmpty());
        assertNull(selected.metadata());
        var bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) { out.writeObject(selected); }
        MetricSnapshot decoded;
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            decoded = (MetricSnapshot) in.readObject();
        }
        assertEquals(selected, decoded);
        assertEquals(9L, decoded.observations().get("parser").values().get("value").value());
        assertThrows(IllegalArgumentException.class, () -> child.observe("parent", parent));
        parent.dispose();
        assertFalse(child.isDisposed());
    }
}
