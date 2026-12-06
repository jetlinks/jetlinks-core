package org.jetlinks.core.device.session;

import org.jetlinks.core.metadata.types.ObjectType;
import org.jetlinks.core.monitor.metrics.MetricSnapshot;
import org.jetlinks.core.utils.MetadataUtils;
import org.jetlinks.core.utils.json.ObjectMappers;
import org.junit.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.core.ResolvableType;

import java.io.*;
import java.util.*;

import static org.junit.Assert.*;

public class DeviceConnectionObservationsTest {
    @Test
    public void requestCopiesItsProjectionAndRejectsInvalidDeviceBatches() {
        var ids = new ArrayList<>(List.of("one"));
        var properties = new ArrayList<>(List.of("transport.bytes"));
        var request = new DeviceConnectionObservationRequest(ids, properties, false);
        ids.clear(); properties.clear();
        assertEquals(List.of("one"), request.deviceIds());
        assertEquals(List.of("transport.bytes"), request.properties());
        for (var invalid : List.of(List.<String>of(), List.of(" "), Collections.nCopies(
            DeviceConnectionObservationRequest.MAX_DEVICE_IDS + 1, "one"))) {
            assertThrows(IllegalArgumentException.class, () -> new DeviceConnectionObservationRequest(invalid, null, false));
        }
    }

    @Test
    public void deviceCompletenessAndSnapshotCopiesAreIndependent() {
        var snapshot = new MetricSnapshot("connection", "instance", 123, Map.of("bytes", new MetricSnapshot.Value(true, Long.MAX_VALUE)));
        var connections = new ArrayList<>(List.of(new DeviceConnectionObservations.Connection("node", "connection", snapshot)));
        var values = new LinkedHashMap<String, List<DeviceConnectionObservations.Connection>>();
        values.put("one", connections); values.put("two", List.of());
        var result = new DeviceConnectionObservations(values, Set.of("node"), Set.of(), Set.of("two"));
        values.clear(); connections.clear();
        assertFalse(result.isComplete());
        assertTrue(result.isComplete("one"));
        assertFalse(result.isComplete("two"));
        assertFalse(result.isComplete("unknown"));
        assertSame(snapshot, result.getConnections().get("one").get(0).observation());
        assertThrows(UnsupportedOperationException.class, () -> result.getConnections().clear());
        assertThrows(IllegalArgumentException.class, () -> new DeviceConnectionObservations(Map.of(), Set.of("node"), Set.of("other")));
        assertFalse(new DeviceConnectionObservations(Map.of(), Set.of(), Set.of()).isComplete());
    }

    @Test
    public void serializedSnapshotPreservesIdentityAndLongPrecision() throws Exception {
        var snapshot = new MetricSnapshot("connection", "instance", 123, Map.of("bytes", new MetricSnapshot.Value(true, Long.MAX_VALUE)));
        var original = new DeviceConnectionObservations(Map.of("one", List.of(
            new DeviceConnectionObservations.Connection("node", "connection", snapshot))), Set.of("node"), Set.of());
        var bytes = new ByteArrayOutputStream();
        try (var output = new ObjectOutputStream(bytes)) { output.writeObject(original); }
        DeviceConnectionObservations decoded;
        try (var input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            decoded = (DeviceConnectionObservations) input.readObject();
        }
        var connection = decoded.getConnections().get("one").get(0);
        assertTrue(decoded.isComplete("one"));
        assertEquals("node", connection.serverId());
        assertEquals("instance", connection.observation().instanceId());
        assertEquals(Long.MAX_VALUE, connection.observation().values().get("bytes").value());
        var json = ObjectMappers.JSON_MAPPER;
        var restored = json.readValue(json.writeValueAsBytes(original), DeviceConnectionObservations.class);
        assertTrue(restored.isComplete("one"));
        assertEquals("instance", restored.getConnections().get("one").get(0).observation().instanceId());
        assertEquals(Long.MAX_VALUE, ((Number) restored.getConnections().get("one").get(0)
            .observation().values().get("bytes").value()).longValue());
    }

    @Test
    public void actualMetadataGenerationRetainsTypesAndEightLanguageDescriptions() {
        var source = new ResourceBundleMessageSource();
        source.setBasename("i18n/jetlinks-core/messages");
        for (var type : List.of(DeviceConnectionObservationRequest.class, DeviceConnectionObservations.class,
            DeviceConnectionObservations.Connection.class)) {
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
        var request = (ObjectType) MetadataUtils.parseType(ResolvableType.forClass(DeviceConnectionObservationRequest.class));
        assertEquals("array", request.getProperty("deviceIds").orElseThrow().getValueType().getId());
        assertEquals("boolean", request.getProperty("metadata").orElseThrow().getValueType().getId());
    }
}
