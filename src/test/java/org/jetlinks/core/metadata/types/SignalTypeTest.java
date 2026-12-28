package org.jetlinks.core.metadata.types;

import org.jetlinks.core.utils.json.ObjectMappers;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class SignalTypeTest {

    @Test
    public void onlyAcceptsBoundedWindowSummaries() {
        SignalType type = (SignalType) DataTypes.lookup("signal").get();
        type.setUnit("m/s²");
        assertEquals(type.getUnit(), ((SignalType) DataTypes.fromJsonNow(type.toJson())).getUnit());
        Map<String, Object> summary = new HashMap<>(Map.of(
            "streamId", "bearing", "runId", "r1", "channelId", "CH7", "firstSampleIndex", "9007199254740993",
            "sampleRateHz", 1_000_000, "sampleCount", 1_000_000, "receivedCount", 980_000, "quality", "incomplete"));
        String json = ObjectMappers.toJsonString(summary);
        assertEquals(summary, type.convert(json));
        assertNull(type.convert(json + "{}"));
        assertNotSame(summary, type.convert(summary));
        summary.put("timeSource", "RECEIVE");
        summary.put("processingStatus", "failed");
        assertEquals(summary, type.validate(summary).assertSuccess());
        summary.remove("processingStatus");
        summary.put("payload", new byte[]{42});
        assertFalse(type.validate(summary).isSuccess());
        summary.remove("payload");
        summary.put("receivedCount", 1_000_001);
        assertNull(type.convert(summary));
        summary.put("receivedCount", 1.25);
        assertNull(type.convert(summary));
        summary.put("receivedCount", 980_000L);
        assertEquals(980_000, type.convert(summary).get("receivedCount"));
        summary.put("firstSampleIndex", 9007199254740993L);
        assertNull(type.convert(summary));
        assertNull(type.convert("{}"));
        assertNull(type.convert("not-json"));
        assertNull(type.convert(" ".repeat(2049)));
    }
}
