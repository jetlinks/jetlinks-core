package org.jetlinks.core.message.property;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.Assert.*;

public class ThingReportPropertyMessageTest {

    @Test
    public void deviceCopyOwnsItsMapsAndKeepsPropertyValues() {
        var nested = Map.of("x", 42);
        var values = new LinkedHashMap<String, Object>();
        values.put("z", nested);
        values.put("a", 7);
        var source = ThingReportPropertyMessage.forDevice("d1").messageId("m1").timestamp(1000)
            .success(values)
            .propertySourceTimes(Map.of("z", 900L, "missing", 800L))
            .propertyStates(Map.of("a", "good", "missing", "offline"));
        source.addHeader("trace", "t1");

        var target = new ReportPropertyMessage();
        ReportPropertyMessage copy = source.copyTo(target);
        assertSame(target, copy);
        assertEquals("d1", copy.getDeviceId());
        assertEquals("m1", copy.getMessageId());
        assertEquals(1000L, copy.getTimestamp());
        assertEquals(source.getHeaders(), copy.getHeaders());
        assertEquals(values, copy.getProperties());
        assertEquals(List.of("z", "a"), List.copyOf(copy.getProperties().keySet()));
        assertSame(nested, copy.getProperties().get("z"));
        assertEquals(source.getPropertySourceTimes(), copy.getPropertySourceTimes());
        assertEquals(source.getPropertyStates(), copy.getPropertyStates());
        assertNotSame(source.getHeaders(), copy.getHeaders());
        assertNotSame(values, copy.getProperties());
        assertNotSame(source.getPropertySourceTimes(), copy.getPropertySourceTimes());
        assertNotSame(source.getPropertyStates(), copy.getPropertyStates());
    }

    @Test
    public void thingCopyFiltersEachMapByTheSelectedKeys() {
        ThingReportPropertyMessage source = new DefaultReportPropertyMessage().thingId("asset", "room")
            .success(Map.of("x", 1, "y", 2, "drop", 3))
            .propertySourceTimes(Map.of("x", 100L, "drop", 200L, "missing", 300L))
            .propertyStates(Map.of("y", "ok", "drop", "bad"));
        var target = new DefaultReportPropertyMessage();
        DefaultReportPropertyMessage copy = source.copyTo(target, Set.of("y", "x", "missing"));
        assertSame(target, copy);
        assertEquals("asset", copy.getThingType());
        assertEquals("room", copy.getThingId());
        assertEquals(Map.of("x", 1, "y", 2), copy.getProperties());
        assertEquals(Map.of("x", 100L, "missing", 300L), copy.getPropertySourceTimes());
        assertEquals(Map.of("y", "ok"), copy.getPropertyStates());
    }

    @Test
    public void emptySelectionDoesNotInventMetadata() {
        var source = ThingReportPropertyMessage.forDevice("d1").success(Map.of("x", 1));
        var copy = source.copyTo(new ReportPropertyMessage(), Set.of());
        assertEquals(Map.of(), copy.getProperties());
        assertNull(copy.getHeaders());
        assertNull(copy.getPropertySourceTimes());
        assertNull(copy.getPropertyStates());
    }
}
