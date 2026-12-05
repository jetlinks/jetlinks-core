package org.jetlinks.core.monitor.metrics;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.io.Serializable;
import java.util.Collections;
import java.util.Map;

/**
 * 一次请求的值快照，不含 target、读取器或 Throwable。
 * available=true 时保留 getter 的零值和 null；false 表示本次读取失败。
 *
 * @since 1.3.3
 */
@Schema(title = "对象指标快照", description = "本次读取的弱一致值与可选描述，不含运行对象、读取器、报文或异常实例")
public record MetricSnapshot(
    @Schema(title = "观测范围", description = "所属对象内的范围或子视图名称，不表示设备归属或全局唯一身份") String scope,
    @Schema(title = "观测实例标识", description = "所观测运行实例的稳定标识，临时引用重建不改变；owner替换后变化，不能跨实例串接累计或速率基线") String instanceId,
    @Schema(title = "采样时间", description = "本次读取的epoch毫秒时间，不表示跨节点一致时刻") long sampledAt,
    @Schema(title = "指标读取结果", description = "按指标ID索引，仅包含投影选中的指标；每项单独判断available") Map<String, Value> values,
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    @Schema(title = "子对象观测", description = "按子视图名称索引，各自保留实例身份；空投影仍可包含身份和所请求的描述") Map<String, MetricSnapshot> observations,
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(title = "指标元数据", description = "仅metadata=true时附带的只读描述；描述本身不表示已采样到值") Map<String, Object> metadata) implements Serializable {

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

    @Schema(name = "MetricSnapshotValue", title = "单项指标读取结果")
    public record Value(
        @Schema(title = "读取是否可用", description = "true表示getter读取成功，零值和null均可能是有效值；false表示本次单项读取失败") boolean available,
        @Schema(title = "读取值", description = "按指标元数据解释类型与单位；available=false时不可用，不能以零代替未知值", nullable = true) Object value) implements Serializable {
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
