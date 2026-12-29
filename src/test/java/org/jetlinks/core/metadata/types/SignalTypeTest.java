package org.jetlinks.core.metadata.types;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.jetlinks.core.utils.SerializeUtils;
import org.jetlinks.core.utils.json.ObjectMappers;
import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.*;

public class SignalTypeTest {

    @Test
    public void keepsTypedValuesAndPreservesJsonPrecision() {
        SignalSummary summary = new SignalSummary("bearing", "r1", "CH7", 9_007_199_254_740_993L,
                                                  100, 100, 90, SignalSummary.Quality.incomplete,
                                                  SignalTimeSource.RECEIVE, "custom");
        SignalType type = new SignalType();
        assertSame(summary, type.convert(summary));
        assertSame(summary, type.validate(summary).assertSuccess());
        Map<String, Object> value = summary.toJson();
        assertEquals("9007199254740993", value.get("firstSampleIndex"));
        assertEquals("incomplete", value.get("quality"));
        assertEquals("RECEIVE", value.get("timeSource"));
        assertEquals("custom", value.get("processingStatus"));
        assertEquals(summary, SignalSummary.of(value));
        String json = ObjectMappers.toJsonString(summary);
        assertEquals(summary, type.format(json));
        assertEquals(value, ObjectMappers.parseJson(json, Map.class));
        assertEquals(value, SerializeUtils.convertToSafelySerializable(summary));
        assertEquals(value, SerializeUtils.convertToSafelySerializable(summary, false));
        assertEquals(summary, ObjectMappers.parseJson(json, SignalSummary.class));
        assertThrows(UnsupportedOperationException.class, () -> summary.fromJson(summary.toJson()));
        value.put("payload", "forbidden");
        assertNull(type.convert(value));
        assertNull(SignalSummary.of(ObjectMappers.toJsonString(value)));
    }

    @Test
    public void roundTripsMissingAndNullOptionalFields() throws Exception {
        var mapper = new ObjectMapper();
        var summary = new SignalSummary("s", "r", "c", 0, 10, 10, 10, SignalSummary.Quality.good, null, null);
        String json = mapper.writeValueAsString(summary);
        assertEquals(summary.toJson(), mapper.readValue(json, Map.class));
        assertEquals(summary, mapper.readValue(json, SignalSummary.class));

        var previous = summary.toJson();
        previous.put("timeSource", null);
        previous.put("processingStatus", null);
        assertEquals(summary, SignalSummary.of(mapper.writeValueAsString(previous)));
    }

    @Test
    public void rejectsInvalidWindowFields() {
        SignalSummary summary = new SignalSummary("s", "r", "c", 0, 10, 10, 10, SignalSummary.Quality.good, null, null);
        Map<String, Object> value = summary.toJson();
        assertFalse(value.containsKey("timeSource"));
        assertFalse(value.containsKey("processingStatus"));
        assertEquals(summary, SignalSummary.of(value));
        value.put("timeSource", "unknown");
        assertNull(SignalSummary.of(value));
        value.remove("timeSource");
        value.put("receivedCount", 9);
        assertNull(SignalSummary.of(value));
        value.put("receivedCount", 10);
        for (String index : new String[]{"-1", "01", "+2", Long.toString(Long.MAX_VALUE)}) {
            value.put("firstSampleIndex", index);
            assertNull(SignalSummary.of(value));
        }
    }

    @Test
    public void onlyAcceptsBoundedWindowSummaries() {
        SignalType type = (SignalType) DataTypes.lookup("signal").get();
        type.setUnit("m/s²");
        assertEquals(type.getUnit(), ((SignalType) DataTypes.fromJsonNow(type.toJson())).getUnit());
        Map<String, Object> summary = new HashMap<>(Map.of(
            "streamId", "bearing", "runId", "r1", "channelId", "CH7", "firstSampleIndex", "9007199254740993",
            "sampleRateHz", 1_000_000, "sampleCount", 1_000_000, "receivedCount", 980_000, "quality", "incomplete"));
        String json = ObjectMappers.toJsonString(summary);
        SignalSummary converted = type.convert(json);
        assertEquals(9_007_199_254_740_993L, converted.firstSampleIndex());
        assertEquals(summary, converted.toJson());
        assertNull(type.convert(json + "{}"));
        assertEquals(converted, type.convert(summary));
        summary.put("timeSource", "RECEIVE");
        summary.put("processingStatus", "failed");
        SignalSummary validated = (SignalSummary) type.validate(summary).assertSuccess();
        assertEquals(SignalTimeSource.RECEIVE, validated.timeSource());
        assertEquals(SignalSummary.STATUS_FAILED, validated.processingStatus());
        assertNull(converted.processingStatus());
        summary.remove("processingStatus");
        summary.put("payload", new byte[]{42});
        assertFalse(type.validate(summary).isSuccess());
        summary.remove("payload");
        summary.put("receivedCount", 1_000_001);
        assertNull(type.convert(summary));
        summary.put("receivedCount", 1.25);
        assertNull(type.convert(summary));
        summary.put("receivedCount", 980_000L);
        assertEquals(980_000, type.convert(summary).receivedCount());
        summary.put("firstSampleIndex", 9007199254740993L);
        assertNull(type.convert(summary));
        assertNull(type.convert("{}"));
        assertNull(type.convert("not-json"));
        assertNull(type.convert(" ".repeat(2049)));
    }
}
