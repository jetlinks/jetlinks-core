package org.jetlinks.core.monitor.metrics;

/**
 * 被计量尝试的类别，不由累计执行次数推断。
 * 元数据仅限定测量含义，不隐含采样、聚合或健康判定。
 *
 * @since 1.3.3
 */
public enum MetricAttempt {
    /** 契约明确记录的重试尝试，不代表重试成功。 */
    retry
}
