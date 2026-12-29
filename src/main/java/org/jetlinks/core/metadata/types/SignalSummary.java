package org.jetlinks.core.metadata.types;

import com.alibaba.fastjson.JSONObject;
import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import com.fasterxml.jackson.databind.annotation.JsonSerialize;
import com.fasterxml.jackson.databind.ser.std.ToStringSerializer;
import org.jetlinks.core.metadata.Jsonable;
import org.jetlinks.core.utils.json.ObjectMappers;

import javax.annotation.Nullable;
import java.io.Serializable;
import java.util.Map;
import java.util.Set;

/**
 * 单通道的窗口接收摘要。内部用长整型计算位置，JSON 中使用十进制字符串以保留精度。
 * 时间来源和处理状态缺省时不写入属性。
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record SignalSummary(String streamId,
                            String runId,
                            String channelId,
                            @JsonSerialize(using = ToStringSerializer.class) long firstSampleIndex,
                            int sampleRateHz,
                            int sampleCount,
                            int receivedCount,
                            Quality quality,
                            @Nullable SignalTimeSource timeSource,
                            @Nullable String processingStatus) implements Serializable, Jsonable {

    public enum Quality {
        good, incomplete
    }

    public static final String STATUS_FAILED = "failed";
    public static final String STATUS_CHANGED = "changed";

    /** 摘要 JSON 读写共用的字符数上限。 */
    public static final int MAX_JSON_LENGTH = 2048;

    private static final int MAX_TEXT_LENGTH = 64;
    private static final Set<String> FIELDS = Set.of(
        "streamId", "runId", "channelId", "firstSampleIndex", "sampleRateHz",
        "sampleCount", "receivedCount", "quality", "timeSource", "processingStatus");
    private static final ObjectReader READER = ObjectMappers.JSON_MAPPER
        .readerFor(Map.class)
        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    /** 由属性值或存储 JSON 恢复摘要，非法输入返回 null。 */
    @Nullable
    public static SignalSummary of(Object value) {
        if (value instanceof SignalSummary summary) {
            return summary.valid() ? summary : null;
        }
        if (value instanceof String text && text.length() <= MAX_JSON_LENGTH) {
            try {
                value = READER.readValue(text);
            } catch (JsonProcessingException e) {
                return null;
            }
        }
        return value instanceof Map<?, ?> map ? fromMap(map) : null;
    }

    // 不允许 Jackson 将小数截断为点数，或将数字形式的大序号隐式转成字符串。
    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    private static SignalSummary fromMap(Map<?, ?> map) {
        for (Object key : map.keySet()) {
            if (!(key instanceof String name) || !FIELDS.contains(name)) {
                return null;
            }
        }
        if (!(map.get("streamId") instanceof String stream)
            || !(map.get("runId") instanceof String run)
            || !(map.get("channelId") instanceof String channel)
            || !(map.get("firstSampleIndex") instanceof String index) || !validText(index)
            || !(map.get("quality") instanceof String quality)
            || map.get("timeSource") != null && !(map.get("timeSource") instanceof String)
            || map.get("processingStatus") != null && !(map.get("processingStatus") instanceof String)) {
            return null;
        }
        try {
            long first = Long.parseLong(index);
            if (!Long.toString(first).equals(index)) {
                return null;
            }
            String source = (String) map.get("timeSource");
            SignalSummary summary = new SignalSummary(
                stream, run, channel, first, count(map.get("sampleRateHz")), count(map.get("sampleCount")),
                count(map.get("receivedCount")), Quality.valueOf(quality),
                source == null ? null : SignalTimeSource.valueOf(source), (String) map.get("processingStatus"));
            return summary.valid() ? summary : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private boolean valid() {
        return validText(streamId) && validText(runId) && validText(channelId)
            && sampleRateHz > 0 && sampleCount > 0 && receivedCount >= 0 && receivedCount <= sampleCount
            && firstSampleIndex >= 0 && firstSampleIndex <= Long.MAX_VALUE - sampleCount
            && (quality == Quality.incomplete || quality == Quality.good && receivedCount == sampleCount)
            && (processingStatus == null || validText(processingStatus));
    }

    private static boolean validText(String value) {
        return value != null && value.length() <= MAX_TEXT_LENGTH && !value.isBlank();
    }

    private static int count(Object value) {
        if (value instanceof Integer number) {
            return number;
        }
        return value instanceof Long number && number >= 0 && number <= Integer.MAX_VALUE ? number.intValue() : -1;
    }

    /** 安全转换也沿用 Jackson 的大序号和可选字段规则。 */
    @Override
    public JSONObject toJson() {
        return ObjectMappers.JSON_MAPPER.convertValue(this, JSONObject.class);
    }

    @Override
    public void fromJson(JSONObject json) {
        throw new UnsupportedOperationException("Use SignalSummary.of to read an immutable summary");
    }
}
