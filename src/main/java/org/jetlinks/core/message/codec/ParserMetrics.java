package org.jetlinks.core.message.codec;

import org.jetlinks.core.annotation.metric.*;
import org.jetlinks.core.monitor.metrics.MetricDirection;
import org.jetlinks.core.monitor.metrics.MetricOutcome;
import org.jetlinks.core.monitor.metrics.MetricDisposition;
import org.jetlinks.core.monitor.metrics.MetricResourceAspect;
import io.swagger.v3.oas.annotations.media.Schema;

/**
 * 单个解析器实例的弱一致只读事实。输入是片段，输出是帧，均不是设备业务成功次数。
 * 丢弃操作不能推断丢包数量；计数从本实例建立开始，读取不清零，不持有报文。
 *
 * @since 1.3.3
 */
public interface ParserMetrics {
    @Schema(title = "输入片段数", description = "解析器累计收到的非空输入片段数，不是设备消息数量")
    @Counter @Direction(MetricDirection.input) long getInputChunks();
    @Schema(title = "输入字节数", description = "解析器累计收到的可读字节，单位字节")
    @Counter(unit = "B") @Direction(MetricDirection.input) long getInputBytes();
    @Schema(title = "输出帧数", description = "累计产出的完整帧数，成功分帧不代表解码或设备业务成功")
    @Counter @Direction(MetricDirection.output) long getOutputFrames();
    @Schema(title = "输出帧字节数", description = "累计产出的完整帧字节，单位字节")
    @Counter(unit = "B") @Direction(MetricDirection.output) long getOutputBytes();
    @Schema(title = "解析异常次数", description = "解析调用抛出的异常累计，不包含正常半包等待，也不推断协议校验失败")
    @Counter @Outcome(MetricOutcome.failure) long getParseErrors();
    @Schema(title = "丢弃操作次数", description = "明确丢弃非空字节区间的操作累计，不代表丢包数量")
    @Counter @Disposition(MetricDisposition.dropped) long getDiscardOperations();
    @Schema(title = "丢弃字节数", description = "明确丢弃的字节累计，单位字节，不按消息或设备归因")
    @Counter(unit = "B") @Disposition(MetricDisposition.dropped) long getDiscardedBytes();
    @Schema(title = "等待超时重置次数", description = "存在未解析数据超过等待策略时，在后续输入触发的重置累计")
    @Counter long getIdleResets();
    @Schema(title = "未解析长度重置次数", description = "未解析数据达到长度策略时触发的重置累计")
    @Counter long getUnparsedResets();
    @Schema(title = "累计缓冲溢出次数", description = "输入追加超过解析器累计缓冲上限的次数")
    @Counter long getBufferOverflows();
    @Schema(title = "当前未解析字节数", description = "当前累计缓冲的可读字节，单位字节，不是待处理消息数")
    @Gauge(unit = "B") @ResourceAspect(MetricResourceAspect.usage) int getBufferedBytes();
    @Schema(title = "当前累计缓冲容量", description = "解析器当前持有的累计缓冲容量，单位字节，不是网络缓冲大小")
    @Gauge(unit = "B") @ResourceAspect(MetricResourceAspect.capacity) int getBufferCapacity();
    @Schema(title = "未解析数据等待起点", description = "epoch毫秒；当前没有等待数据时为空")
    @Timestamp Long getUnparsedSince();
    @Schema(title = "最近解析失败时间", description = "epoch毫秒；尚无失败时为空")
    @Timestamp Long getLastFailureTime();
    /** Stable reason code, never a payload or exception message; null before the first failure. */
    @Schema(title = "最近解析失败原因", description = "稳定原因码，不含报文、异常实例或异常消息；尚无失败时为空")
    @Gauge String getLastFailureReason();
}
