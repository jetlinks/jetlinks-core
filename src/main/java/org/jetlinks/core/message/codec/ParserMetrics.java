package org.jetlinks.core.message.codec;

import org.jetlinks.core.annotation.metric.*;
import org.jetlinks.core.monitor.metrics.MetricDirection;
import org.jetlinks.core.monitor.metrics.MetricOutcome;
import org.jetlinks.core.monitor.metrics.MetricDisposition;
import org.jetlinks.core.monitor.metrics.MetricResourceAspect;

/**
 * 单个解析器实例的弱一致只读事实。输入是片段，输出是帧，均不是设备业务成功次数。
 * 丢弃操作不能推断丢包数量；计数从本实例建立开始，读取不清零，不持有报文。
 *
 * @since 1.3.3
 */
public interface ParserMetrics {
    @Counter @Direction(MetricDirection.input) long getInputChunks();
    @Counter(unit = "B") @Direction(MetricDirection.input) long getInputBytes();
    @Counter @Direction(MetricDirection.output) long getOutputFrames();
    @Counter(unit = "B") @Direction(MetricDirection.output) long getOutputBytes();
    @Counter @Outcome(MetricOutcome.failure) long getParseErrors();
    @Counter @Disposition(MetricDisposition.dropped) long getDiscardOperations();
    @Counter(unit = "B") @Disposition(MetricDisposition.dropped) long getDiscardedBytes();
    @Counter long getIdleResets();
    @Counter long getUnparsedResets();
    @Counter long getBufferOverflows();
    @Gauge(unit = "B") @ResourceAspect(MetricResourceAspect.usage) int getBufferedBytes();
    @Gauge(unit = "B") @ResourceAspect(MetricResourceAspect.capacity) int getBufferCapacity();
    @Timestamp Long getUnparsedSince();
    @Timestamp Long getLastFailureTime();
    /** Stable reason code, never a payload or exception message; null before the first failure. */
    @Gauge String getLastFailureReason();
}
