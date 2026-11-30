package org.jetlinks.core.monitor.metrics;

/**
 * 来源明确声明的原因限定，不自动推导结果。
 * 元数据仅限定测量含义，不隐含采样、聚合或健康判定。
 *
 * @since 1.3.3
 */
public enum MetricReason {
    /** 未在规定期限完成；是否计为失败由具体来源声明。 */
    timeout
}
