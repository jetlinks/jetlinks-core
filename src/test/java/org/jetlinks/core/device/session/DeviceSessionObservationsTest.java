package org.jetlinks.core.device.session;

import org.jetlinks.core.metadata.types.ObjectType;
import org.jetlinks.core.monitor.metrics.MetricSnapshot;
import org.jetlinks.core.server.ConnectionMetricsInfo;
import org.jetlinks.core.utils.MetadataUtils;
import org.jetlinks.core.utils.json.ObjectMappers;
import org.junit.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.core.ResolvableType;

import java.io.*;
import java.util.*;

import static org.junit.Assert.*;

public class DeviceSessionObservationsTest {
    @Test
    public void requestCopiesItsProjectionAndRejectsInvalidDeviceBatches() {
        var ids = new ArrayList<>(List.of("one"));
        var properties = new ArrayList<>(List.of("connections.bytes"));
        var request = new DeviceSessionObservationBatchRequest(ids, properties, false);
        ids.clear(); properties.clear();
        assertEquals(List.of("one"), request.deviceIds());
        assertEquals(List.of("connections.bytes"), request.properties());
        for (var invalid : List.of(List.<String>of(), List.of(" "), Collections.nCopies(
            DeviceSessionObservationBatchRequest.MAX_DEVICE_IDS + 1, "one"))) {
            assertThrows(IllegalArgumentException.class, () -> new DeviceSessionObservationBatchRequest(invalid, null, false));
        }
    }

    @Test
    public void deviceCompletenessAndSnapshotCopiesAreIndependent() {
        var snapshot = new MetricSnapshot("connection", "instance", 123, Map.of("bytes", new MetricSnapshot.Value(true, Long.MAX_VALUE)));
        var connections = new ArrayList<>(List.of(new DeviceSessionObservations.Connection("node", "connection", snapshot)));
        var values = new LinkedHashMap<String, List<DeviceSessionObservations.Session>>();
        values.put("one", List.of(session(connections))); values.put("two", List.of());
        var result = new DeviceSessionObservations(values, Set.of("node"), Set.of(), Set.of("two"));
        values.clear(); connections.clear();
        assertFalse(result.isComplete());
        assertTrue(result.isComplete("one"));
        assertFalse(result.isComplete("two"));
        assertFalse(result.isComplete("unknown"));
        assertSame(snapshot, result.getSessions().get("one").get(0).connections().get(0).observation());
        assertThrows(UnsupportedOperationException.class, () -> result.getSessions().clear());
        assertThrows(IllegalArgumentException.class, () -> new DeviceSessionObservations(Map.of(), Set.of("node"), Set.of("other")));
        assertFalse(new DeviceSessionObservations(Map.of(), Set.of(), Set.of()).isComplete());
    }

    @Test
    public void serializedSnapshotPreservesIdentityAndLongPrecision() throws Exception {
        var snapshot = new MetricSnapshot("connection", "instance", 123, Map.of("bytes", new MetricSnapshot.Value(true, Long.MAX_VALUE)));
        var original = new DeviceSessionObservations(Map.of("one", List.of(
            session(List.of(new DeviceSessionObservations.Connection("node", "connection", snapshot))))), Set.of("node"), Set.of());
        var bytes = new ByteArrayOutputStream();
        try (var output = new ObjectOutputStream(bytes)) { output.writeObject(original); }
        DeviceSessionObservations decoded;
        try (var input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            decoded = (DeviceSessionObservations) input.readObject();
        }
        var connection = decoded.getSessions().get("one").get(0).connections().get(0);
        assertTrue(decoded.isComplete("one"));
        assertEquals("node", connection.serverId());
        assertEquals("instance", connection.observation().instanceId());
        assertEquals(Long.MAX_VALUE, connection.observation().values().get("bytes").value());
        var json = ObjectMappers.JSON_MAPPER;
        var restored = json.readValue(json.writeValueAsBytes(original), DeviceSessionObservations.class);
        assertTrue(restored.isComplete("one"));
        assertEquals("instance", restored.getSessions().get("one").get(0).connections().get(0).observation().instanceId());
        assertEquals(Long.MAX_VALUE, ((Number) restored.getSessions().get("one").get(0).connections().get(0)
            .observation().values().get("bytes").value()).longValue());
    }

    private static DeviceSessionObservations.Session session(List<DeviceSessionObservations.Connection> connections) {
        var facts = new DeviceSessionStatistics();
        facts.setSessionCount(1);
        facts.setSessionConnectTime(123);
        return new DeviceSessionObservations.Session("session", "node", true, facts, connections);
    }

    @Test
    public void projectionsSeparateStatisticsAndConnectionSources() {
        var request = new DeviceSessionObservationBatchRequest(List.of("one"),
            List.of("statistics.sessionConnectTime", "connections.parser.inputBytes"), false);
        assertEquals(List.of("sessionConnectTime"), request.statistics());
        assertEquals(List.of("parser.inputBytes"), request.connections());
        assertTrue(request.includes("statistics"));
        assertFalse(new DeviceSessionObservationBatchRequest(List.of("one"), List.of(), false).includes("connections"));
        assertEquals(List.of(), request.connectionMetrics());
        var fixed = new DeviceSessionObservationBatchRequest(List.of("one"),
            List.of("connections.metrics.readBytes", "connections.metrics.writeBytes"), false);
        assertEquals(List.of("readBytes", "writeBytes"), fixed.connectionMetrics());
        assertTrue(fixed.includes("connections.metrics"));
        for (var properties : List.of(List.of("connections"), List.of("connections.metrics"))) {
            var all = new DeviceSessionObservationBatchRequest(List.of("one"), properties, false);
            assertNull(all.connectionMetrics());
            assertTrue(all.includes("connections.metrics"));
        }
    }

    @Test
    public void fixedConnectionEvidenceRoundTripsWithoutParserOrPrecisionLoss() throws Exception {
        var metrics = new ConnectionMetricsInfo(Long.MAX_VALUE, Long.MAX_VALUE - 1, 10, 20, Long.MAX_VALUE - 2, 0, 0);
        var original = new DeviceSessionObservations.Connection("node", "same-route", null, metrics, "fixed-owner", 123L);
        var bytes = new ByteArrayOutputStream();
        try (var output = new ObjectOutputStream(bytes)) { output.writeObject(original); }
        try (var input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertFixedEvidence((DeviceSessionObservations.Connection) input.readObject());
        }
        var json = ObjectMappers.JSON_MAPPER;
        assertFixedEvidence(json.readValue(json.writeValueAsBytes(original), DeviceSessionObservations.Connection.class));
        var legacy = new DeviceSessionObservations.Connection("node", "connection", new MetricSnapshot("connection", "parser-owner", 10, Map.of()));
        var payload = json.valueToTree(legacy);
        ((com.fasterxml.jackson.databind.node.ObjectNode) payload).remove(List.of("metrics", "instanceId", "sampledAt"));
        var restored = json.treeToValue(payload, DeviceSessionObservations.Connection.class);
        assertNull(restored.metrics());
        assertNull(restored.instanceId());
        assertNull(restored.sampledAt());
        assertEquals("parser-owner", restored.observation().instanceId());
    }

    private static void assertFixedEvidence(DeviceSessionObservations.Connection connection) {
        assertNull(connection.observation());
        assertEquals("fixed-owner", connection.instanceId());
        assertEquals(Long.valueOf(123), connection.sampledAt());
        assertTrue(connection.metrics().isAvailable());
        assertEquals(Long.MAX_VALUE, connection.metrics().getReadBytes());
        assertEquals(Long.MAX_VALUE - 1, connection.metrics().getWriteBytes());
        assertEquals(Long.MAX_VALUE - 2, connection.metrics().getTotalMessages());
    }

    @Test
    public void actualMetadataGenerationRetainsTypesAndEightLanguageDescriptions() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("i18n/jetlinks-core/messages");
        for (var type : List.of(DeviceSessionObservationBatchRequest.class, DeviceSessionObservations.class,
            DeviceSessionObservations.Connection.class, DeviceSessionObservations.Session.class)) {
            var model = (ObjectType) MetadataUtils.parseType(ResolvableType.forClass(type));
            assertFalse(model.getProperties().isEmpty());
            for (var field : model.getProperties()) {
                for (var language : List.of("zh", "en", "ja", "zh-Hant", "ko", "de", "fr", "es")) {
                    var locale = Locale.forLanguageTag(language);
                    var key = type.getName() + "." + field.getId();
                    assertEquals(key + ":" + language, source.getMessage(key + ".title", null, locale),
                        MetadataUtils.resolveI18nMessage(locale, field, "name", "missing", source));
                    assertEquals(key + ":" + language, source.getMessage(key, null, locale),
                        MetadataUtils.resolveI18nMessage(locale, field, "description", "missing", source));
                }
            }
        }
        var request = (ObjectType) MetadataUtils.parseType(ResolvableType.forClass(DeviceSessionObservationBatchRequest.class));
        assertEquals("array", request.getProperty("deviceIds").orElseThrow().getValueType().getId());
        assertEquals("boolean", request.getProperty("metadata").orElseThrow().getValueType().getId());
        var connection = (ObjectType) MetadataUtils.parseType(ResolvableType.forClass(DeviceSessionObservations.Connection.class));
        assertEquals("object", connection.getProperty("metrics").orElseThrow().getValueType().getId());
        assertEquals("string", connection.getProperty("instanceId").orElseThrow().getValueType().getId());
        assertEquals("long", connection.getProperty("sampledAt").orElseThrow().getValueType().getId());
    }
}
