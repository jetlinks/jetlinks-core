package org.jetlinks.core.metadata.types;

import com.alibaba.fastjson.JSONObject;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectReader;
import lombok.Getter;
import lombok.Setter;
import org.hswebframework.web.i18n.LocaleUtils;
import org.jetlinks.core.metadata.Converter;
import org.jetlinks.core.metadata.ValidateResult;
import org.jetlinks.core.utils.json.ObjectMappers;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 单通道信号的窗口接收摘要。只保存标识、样本范围和处理状态，不承载样本或文件引用。
 * firstSampleIndex 使用十进制字符串，避免 JSON 消费端丢失长整数精度。
 */
@Getter
@Setter
public class SignalType extends AbstractType<SignalType> implements Converter<Map<String, Object>> {

    public static final String ID = "signal";

    private static final ObjectReader SUMMARY_READER = ObjectMappers.JSON_MAPPER
        .readerFor(Map.class)
        .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

    private String unit;

    @Override
    public String getId() {
        return ID;
    }

    @Override
    public String getName() {
        return LocaleUtils.resolveMessage("message.metadata.type.signal", LocaleUtils.current(), "信号");
    }

    @Override
    public JSONObject toJson() {
        JSONObject json = super.toJson();
        json.put("unit", unit);
        return json;
    }

    @Override
    public void fromJson(JSONObject json) {
        super.fromJson(json);
        setUnit(Objects.toString(json.get("unit"), null));
    }

    @Override
    public ValidateResult validate(Object value) {
        Map<String, Object> summary = convert(value);
        return summary == null ? ValidateResult.fail("error.invalid_signal_summary") : ValidateResult.success(summary);
    }

    @Override
    public Map<String, Object> format(Object value) {
        return convert(value);
    }

    /** @return 独立的摘要快照，非法值返回 null */
    @Override
    public Map<String, Object> convert(Object value) {
        if (value instanceof String json && json.length() <= 2048) {
            try {
                value = SUMMARY_READER.readValue(json);
            } catch (JsonProcessingException e) {
                return null;
            }
        }
        if (!(value instanceof Map<?, ?> input) || input.size() < 8 || input.size() > 10) {
            return null;
        }
        int rate = count(input.get("sampleRateHz"));
        int expected = count(input.get("sampleCount"));
        int received = count(input.get("receivedCount"));
        Object quality = input.get("quality");
        if (rate <= 0 || expected <= 0 || received < 0 || received > expected
            || !("incomplete".equals(quality) || ("good".equals(quality) && received == expected))
            || !validText(input.get("streamId")) || !validText(input.get("runId")) || !validText(input.get("channelId"))
            || !(input.get("firstSampleIndex") instanceof String index) || index.isEmpty() || index.length() > 19) {
            return null;
        }
        try {
            long start = Long.parseLong(index);
            if (start < 0 || start > Long.MAX_VALUE - expected || !index.equals(Long.toString(start))) {
                return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("streamId", input.get("streamId"));
        result.put("runId", input.get("runId"));
        result.put("channelId", input.get("channelId"));
        result.put("firstSampleIndex", index);
        result.put("sampleRateHz", rate);
        result.put("sampleCount", expected);
        result.put("receivedCount", received);
        result.put("quality", quality);
        Object status = input.get("processingStatus");
        if (validText(status)) {
            result.put("processingStatus", status);
        }
        Object source = input.get("timeSource");
        if ("DEVICE_UTC".equals(source) || "RECEIVE".equals(source)) {
            result.put("timeSource", source);
        }
        return result.size() == input.size() ? result : null;
    }

    private static boolean validText(Object value) {
        return value instanceof String text && text.length() <= 64 && !text.isBlank();
    }

    private static int count(Object value) {
        if (value instanceof Integer number) {
            return number;
        }
        if (value instanceof Long number && number >= 0 && number <= Integer.MAX_VALUE) {
            return number.intValue();
        }
        return -1;
    }
}
