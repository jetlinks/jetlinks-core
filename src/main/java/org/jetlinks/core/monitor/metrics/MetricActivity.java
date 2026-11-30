package org.jetlinks.core.monitor.metrics;

/**
 * 被测活动的类别，与流向、集合和结果正交。
 * 元数据仅限定测量含义，不隐含采样、聚合或健康判定。
 *
 * @since 1.3.3
 */
public enum MetricActivity {
    /** 契约所定义的执行活动；不指定开始、完成或结果。 */
    execution
}
