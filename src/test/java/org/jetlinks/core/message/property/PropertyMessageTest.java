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
