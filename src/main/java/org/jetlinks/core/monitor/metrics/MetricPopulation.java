package org.jetlinks.core.monitor.metrics;

/**
 * 被计量对象的集合限定，不构成全局互斥或可加和的状态机。
 * 元数据仅限定测量含义，不隐含采样、聚合或健康判定。
 *
 * @since 1.3.3
 */
public enum MetricPopulation {
    /** 在指定边界已接受但尚未完成，可能包含等待及运行。 */
    outstanding,
    /** 尚未进入契约所指处理阶段。 */
    waiting,
    /** 已进入且尚未离开契约所指执行阶段。 */
    running,
    /** 仍在契约所指存活边界内，例如已建立未关闭的连接。 */
    active
}
