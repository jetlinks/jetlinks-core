package org.jetlinks.core.annotation.metric;

import org.jetlinks.core.annotation.Attr;
import org.jetlinks.core.annotation.Expands;
import org.jetlinks.core.monitor.metrics.MetricPopulation;

import java.lang.annotation.*;

import static java.lang.annotation.ElementType.*;

/**
 * 被计量对象的集合限定，不构成全局互斥或可加和的状态机。
 * 与 Counter、Gauge 等组合使用；不声明此注解表示该维度未知或不适用。
 *
 * @since 1.3.3
 */
@Documented
@Target({METHOD, FIELD, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Expands(key = Metric.KEY)
public @interface Population {
    String KEY = "population";

    @Attr(key = KEY)
    MetricPopulation value();
}
