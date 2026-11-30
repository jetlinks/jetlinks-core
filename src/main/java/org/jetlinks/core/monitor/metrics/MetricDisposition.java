package org.jetlinks.core.monitor.metrics;

/**
 * 输入在特定处理边界的处置，不代替执行结果。
 * 元数据仅限定测量含义，不隐含采样、聚合或健康判定。
 *
 * @since 1.3.3
 */
public enum MetricDisposition {
    /** 在指定边界被接纳。 */
    accepted,
    /** 在指定边界未被接纳。 */
    rejected,
    /** 在指定边界被丢弃、不再继续处理。 */
    dropped,
    /** 按处理策略主动排除，不自动表示异常。 */
    filtered
}
