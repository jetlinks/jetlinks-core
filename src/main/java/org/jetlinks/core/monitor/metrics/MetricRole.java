package org.jetlinks.core.monitor.metrics;

/**
 * 指标在当前观测边界测量的角色，与数值含义、统计方式和关注级别正交。
 * output 不表示送达成功，failure 不表示当前仍然故障；具体边界由指标契约声明。
 *
 * @since 1.3.3
 */
public enum MetricRole {
    input,
    output,
    execution,
    pending,
    failure
}
