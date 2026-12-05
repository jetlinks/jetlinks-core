package org.jetlinks.core.monitor.metrics;

/**
 * 对象观测来源。可返回共享引用或在本次读取时创建临时引用，不执行I/O。
 * 调用方只在本次采样内使用返回值，不缓存引用，也不取得运行对象的生命周期所有权。
 *
 * @since 1.3.3
 */
@FunctionalInterface
public interface ObjectMetricsSource {
    /** @return 本次读取使用的引用；未提供能力或来源已关闭时可返回null */
    ObjectMetrics<?> observation();
}
