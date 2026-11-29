package org.jetlinks.core.monitor.metrics;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jetlinks.core.command.AbstractConvertCommand;
import org.jetlinks.core.utils.SerializeUtils;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class MetricSnapshotConversionTest {
    public static class MetricsCommand extends AbstractConvertCommand<MetricSnapshot, MetricsCommand> { }
    public record Envelope(MetricSnapshot metrics) implements Serializable { }
    public static class EnvelopeCommand extends AbstractConvertCommand<Envelope, EnvelopeCommand> { }

    @Test
    public void commandsRestoreNestedMetricValuesAndObservationsFromMaps() {
        Map<String, Object> missing = new LinkedHashMap<>();
        missing.put("available", true);
        missing.put("value", null);
        Map<String, Object> transport = Map.of("scope", "transport", "instanceId", "wire", "sampledAt", 2L,
            "values", Map.of("bytes", Map.of("available", true, "value", 0L)));
        Map<String, Object> wire = Map.of("scope", "driver", "instanceId", "instance", "sampledAt", 9007199254740993L,
            "values", Map.of("missing", missing), "observations", Map.of("transport", transport),
            "metadata", Map.of("unit", "bytes"));

        MetricSnapshot metrics = (MetricSnapshot) new MetricsCommand().createResponseData(wire);
        assertValues(metrics);
        Envelope envelope = (Envelope) new EnvelopeCommand().createResponseData(Map.of("metrics", wire));
        assertValues(envelope.metrics());
        assertSame(metrics, new MetricsCommand().createResponseData(metrics));
    }

    @Test
    public void snapshotsKeepTheSameShapeThroughJsonAndNativeObjectTransport() throws Exception {
        MetricSnapshot transport = new MetricSnapshot("transport", "wire", 2L,
            Map.of("bytes", new MetricSnapshot.Value(true, 0L)));
        MetricSnapshot snapshot = new MetricSnapshot("driver", "instance", 9007199254740993L,
            Map.of("missing", new MetricSnapshot.Value(true, null)), Map.of("transport", transport), Map.of("unit", "bytes"));
        ObjectMapper mapper = new ObjectMapper();
        assertValues(mapper.readValue(mapper.writeValueAsBytes(snapshot), MetricSnapshot.class));

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) { SerializeUtils.writeObject(snapshot, output); }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertValues(SerializeUtils.readObjectAs(input));
        }
        var json = mapper.valueToTree(new MetricSnapshot("empty", "instance", 1L, Map.of()));
        assertFalse(json.has("observations"));
        assertFalse(json.has("metadata"));
    }

    private static void assertValues(MetricSnapshot snapshot) {
        assertEquals("driver", snapshot.getScope());
        assertEquals("instance", snapshot.getInstanceId());
        assertEquals(9007199254740993L, snapshot.getSampledAt());
        assertTrue(snapshot.getValues().get("missing").isAvailable());
        assertNull(snapshot.getValues().get("missing").getValue());
        assertEquals(0L, ((Number) snapshot.getObservations().get("transport").getValues().get("bytes").getValue()).longValue());
        assertEquals("bytes", snapshot.getMetadata().get("unit"));
        assertImmutable(() -> snapshot.getValues().clear());
        assertImmutable(() -> snapshot.getObservations().clear());
    }

    private static void assertImmutable(Runnable mutation) {
        try { mutation.run(); fail("Snapshot maps must remain read-only"); }
        catch (UnsupportedOperationException expected) { }
    }
}
