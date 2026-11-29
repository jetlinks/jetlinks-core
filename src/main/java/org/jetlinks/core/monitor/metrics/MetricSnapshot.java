package org.jetlinks.core.monitor.metrics;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Getter;

import java.io.Serializable;
import java.util.Collections;
import java.util.Map;

/**
 * 一次请求的值快照，不含 target、读取器或 Throwable。
 * available=true 时保留 getter 的零值和 null；false 表示本次读取失败。
 *
 * @since 1.3.3
 */
@Getter
public final class MetricSnapshot implements Serializable {
    private final String scope;
    private final String instanceId;
    private final long sampledAt;
    private final Map<String, Value> values;
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    private final Map<String, MetricSnapshot> observations;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private final Map<String, Object> metadata;

    @JsonCreator
    public MetricSnapshot(@JsonProperty("scope") String scope,
                          @JsonProperty("instanceId") String instanceId,
                          @JsonProperty("sampledAt") long sampledAt,
                          @JsonProperty("values") Map<String, Value> values,
                          @JsonProperty("observations") Map<String, MetricSnapshot> observations,
                          @JsonProperty("metadata") Map<String, Object> metadata) {
        this.scope = scope;
        this.instanceId = instanceId;
        this.sampledAt = sampledAt;
        this.values = values.isEmpty() ? Collections.emptyMap() : Collections.unmodifiableMap(values);
        this.observations = observations == null || observations.isEmpty() ? Map.of() : Collections.unmodifiableMap(observations);
        this.metadata = metadata;
    }

    public MetricSnapshot(String scope, String instanceId, long sampledAt, Map<String, Value> values) {
        this(scope, instanceId, sampledAt, values, null, null);
    }

    @Getter
    public static final class Value implements Serializable {
        private static final Value UNAVAILABLE = new Value(false, null);
        private final boolean available;
        private final Object value;

        @JsonCreator
        public Value(@JsonProperty("available") boolean available, @JsonProperty("value") Object value) {
            this.available = available;
            this.value = value;
        }

        static Value available(Object value) {
            return new Value(true, value);
        }

        static Value unavailable() {
            return UNAVAILABLE;
        }
    }
}
