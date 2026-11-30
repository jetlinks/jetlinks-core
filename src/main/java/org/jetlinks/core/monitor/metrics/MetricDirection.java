package org.jetlinks.core.monitor.metrics;

/**
 * 相对于来源声明的处理边界的流向。
 * 元数据仅限定测量含义，不隐含采样、聚合或健康判定。
 *
 * @since 1.3.3
 */
public enum MetricDirection {
    /** 进入所声明边界。 */
    input,
    /** 离开所声明边界，不表示对端完成或确认。 */
    output
}
