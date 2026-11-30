package org.jetlinks.core.monitor.metrics;

/**
 * 被测资源的度量方面，资源身份、单位及分母仍由属性契约说明。
 * 元数据仅限定测量含义，不隐含采样、聚合或健康判定。
 *
 * @since 1.3.3
 */
public enum MetricResourceAspect {
    /** 所声明资源边界下的占用或消耗量。 */
    usage,
    /** 所声明资源的总容量，不是观测最大值或告警阈值。 */
    capacity,
    /** 约束当前资源使用的策略上限，不表示物理容量。 */
    limit,
    /** 当前主体仍可使用的资源余量，不自动等于容量减用量。 */
    remaining
}
