package org.jetlinks.core.monitor.metrics;

import org.jetlinks.core.annotation.metric.Gauge;
import org.junit.Test;
import java.io.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.jetlinks.core.device.session.DeviceConnectionInfo;
import org.jetlinks.core.message.codec.EncodedMessage;
import org.jetlinks.core.server.ClientConnection;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Flux;
import static org.junit.Assert.*;

public class OwnedObservationTest {
    public interface View { @Gauge long getValue(); }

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
        assertNull(DeviceConnectionInfo.of(connection).getObservation());
        assertEquals(0, lookups.get());
        var schema = DeviceConnectionInfo.of(connection, List.of(), true).getObservation();
        assertEquals(0, reads.get());
        assertNotNull(schema.metadata());
        var value = DeviceConnectionInfo.of(connection, List.of("value"), false).getObservation();
        assertEquals(1, reads.get());
        assertEquals(schema.instanceId(), value.instanceId());
        assertEquals(123L, value.values().get("value").value());
        assertNull(value.metadata());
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
