package org.jetlinks.core.monitor.metrics;

/**
 * 被计量对象或事件的结果筛选条件，不是对当前对象的状态断言。
 * 元数据仅限定测量含义，不隐含采样、聚合或健康判定。
 *
 * @since 1.3.3
 */
public enum MetricOutcome {
    /** 满足指定边界的成功条件。 */
    success,
    /** 满足指定边界的失败条件，不代表整个运行对象当前故障。 */
    failure,
    /** 因取消而终止，不自动归为成功或失败。 */
    cancelled
}
