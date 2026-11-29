package org.jetlinks.core.monitor.metrics;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.io.Serializable;
import java.util.Collections;
import java.util.Map;

/**
 * 一次请求的值快照，不含 target、读取器或 Throwable。
 * available=true 时保留 getter 的零值和 null；false 表示本次读取失败。
 *
 * @since 1.3.3
 */
public record MetricSnapshot(String scope, String instanceId, long sampledAt, Map<String, Value> values,
                             @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, MetricSnapshot> observations,
                             @JsonInclude(JsonInclude.Include.NON_NULL) Map<String, Object> metadata) implements Serializable {

    public MetricSnapshot {
        values = values.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(values);
        observations = observations == null || observations.isEmpty() ? Map.of() : Collections.unmodifiableMap(observations);
    }

    public MetricSnapshot(String scope, String instanceId, long sampledAt, Map<String, Value> values) {
        this(scope, instanceId, sampledAt, values, null, null);
    }

    public String getScope() { return scope; }
    public String getInstanceId() { return instanceId; }
    public long getSampledAt() { return sampledAt; }
    public Map<String, Value> getValues() { return values; }
    public Map<String, MetricSnapshot> getObservations() { return observations; }
    public Map<String, Object> getMetadata() { return metadata; }

    public record Value(boolean available, Object value) implements Serializable {
        private static final Value UNAVAILABLE = new Value(false, null);

        public boolean isAvailable() { return available; }
        public Object getValue() { return value; }

        static Value available(Object value) {
            return new Value(true, value);
        }

        static Value unavailable() {
            return UNAVAILABLE;
        }
    }
}
