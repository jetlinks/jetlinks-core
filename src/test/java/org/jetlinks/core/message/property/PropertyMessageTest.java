package org.jetlinks.core.message.property;

import org.junit.Test;
import org.springframework.util.SerializationUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class PropertyMessageTest {

    @Test
    public void copyingSelectedReportPropertiesPreservesTheFailedWriteReply() {
        var value = Map.of("n", 42);
        var source = new ReportPropertyMessage().deviceId("d1").messageId("report").timestamp(10)
            .success(Map.of("x", value, "drop", 1))
            .propertySourceTimes(Map.of("missing", 9L))
            .propertyStates(Map.of("x", "ok", "missing", "offline"));
        source.addHeader("trace", "source");
        var target = new WritePropertyMessageReply().deviceId("d2").messageId("write").timestamp(20)
            .error("denied", "read only");
        target.addHeader("trace", "target");

        WritePropertyMessageReply copy = source.copyPropertiesTo(target, Set.of("x", "missing"));
        assertSame(target, copy);
        assertEquals("d2", copy.getDeviceId());
        assertEquals("write", copy.getMessageId());
        assertEquals(20L, copy.getTimestamp());
        assertEquals(Map.of("trace", "target"), copy.getHeaders());
        assertFailed(copy);
        assertEquals(Set.of("x"), copy.getProperties().keySet());
        assertSame(value, copy.getProperties().get("x"));
        assertEquals(source.getPropertySourceTimes(), copy.getPropertySourceTimes());
        assertEquals(source.getPropertyStates(), copy.getPropertyStates());
        assertNotSame(source.getProperties(), copy.getProperties());
        assertNotSame(source.getPropertySourceTimes(), copy.getPropertySourceTimes());
        assertNotSame(source.getPropertyStates(), copy.getPropertyStates());
    }

    @Test
    public void copyingAllReadReplyPropertiesDistinguishesNullAndEmptyMaps() {
        PropertyMessage source = new ReadPropertyMessageReply().propertySourceTimes(Map.of());
        var target = new ReportPropertyMessage().success(Map.of("old", 1))
            .propertySourceTimes(Map.of("old", 10L))
            .propertyStates(Map.of("old", "ok"));

        source.copyPropertiesTo(target, null);
        assertNull(target.getProperties());
        assertEquals(Map.of(), target.getPropertySourceTimes());
        assertNotSame(source.getPropertySourceTimes(), target.getPropertySourceTimes());
        assertNull(target.getPropertyStates());
    }

    @Test
    public void replacesOnlySelectedPropertiesAndTheirExplicitMetadata() {
        var original = new LinkedHashMap<String, Object>();
        original.put("z", 1);
        original.put("empty", 2);
        original.put("a", 3);
        original.put("drop", 4);
        original.put("x", 5);
        var target = new ReportPropertyMessage().success(original)
            .propertySourceTimes(Map.of("z", 10L, "x", 11L, "drop", 12L))
            .propertyStates(Map.of("a", "ok", "empty", "old", "drop", "old"));
        var updated = new LinkedHashMap<String, Object>();
        updated.put("x", 6);
        updated.put("z", 7);
        updated.put("empty", null);
        var source = new ReportPropertyMessage().success(updated)
            .propertySourceTimes(Map.of("empty", 20L, "drop", 21L, "z", 22L))
            .propertyStates(Map.of("x", "new", "drop", "bad", "a", "bad"));

        assertSame(target, target.replaceProperties(Set.of("empty", "drop", "x"), source));
        assertEquals(List.of("z", "a", "x", "empty"), List.copyOf(target.getProperties().keySet()));
        assertEquals(1, target.getProperties().get("z"));
        assertEquals(3, target.getProperties().get("a"));
        assertEquals(6, target.getProperties().get("x"));
        assertTrue(target.getProperties().containsKey("empty"));
        assertNull(target.getProperties().get("empty"));
        assertEquals(Map.of("z", 10L, "empty", 20L), target.getPropertySourceTimes());
        assertEquals(Map.of("a", "ok", "x", "new"), target.getPropertyStates());
    }

    @Test
    public void emptySelectionIsANoOpAndNullSourceRemovesSelectedKeys() {
        var target = new ReportPropertyMessage().success(Map.of("x", 1, "y", 2))
            .propertySourceTimes(Map.of("x", 10L))
            .propertyStates(Map.of("x", "ok"));
        var values = target.getProperties();
        assertSame(target, target.replaceProperties(Set.of(), null));
        assertSame(values, target.getProperties());
        target.replaceProperties(Set.of("x"), null);
        assertEquals(Map.of("y", 2), target.getProperties());
        assertNull(target.getPropertySourceTimes());
        assertNull(target.getPropertyStates());
    }

    @Test
    public void editingPropertiesDoesNotTurnFailedWritesIntoSuccess() {
        for (WriteThingPropertyMessageReply reply : List.<WriteThingPropertyMessageReply>of(
            new WritePropertyMessageReply(), new DefaultWritePropertyMessageReply())) {
            reply.error("denied", "read only");
            assertFailed(SerializationUtils.clone(reply));
            reply.properties(Map.of("keep", 1, "x", 2));
            assertFailed(reply);
            reply.propertySourceTimes(Map.of("x", 10L));
            reply.propertyStates(Map.of("x", "old"));
            reply.mergeProperties(Map.of("x", 3));
            assertFailed(reply);
            reply.mergeProperties(Map.of("y", 4));
            assertFailed(reply);
            assertEquals(Map.of("keep", 1, "x", 3, "y", 4), reply.getProperties());
            assertEquals(Map.of("x", 10L), reply.getPropertySourceTimes());
            assertEquals(Map.of("x", "old"), reply.getPropertyStates());
            reply.replaceProperties(Set.of("x"), new ReportPropertyMessage().success(Map.of("x", 5)));
            assertFailed(reply);
            assertEquals(Map.of("keep", 1, "x", 5, "y", 4), reply.getProperties());
            assertFailed(SerializationUtils.clone(reply));
            reply.success(Map.of("x", 6));
            assertTrue(reply.isSuccess());
        }
    }

    private static void assertFailed(WriteThingPropertyMessageReply reply) {
        assertFalse(reply.isSuccess());
        assertEquals("denied", reply.getCode());
        assertEquals("read only", reply.getMessage());
    }
}
