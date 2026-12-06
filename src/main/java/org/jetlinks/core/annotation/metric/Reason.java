package org.jetlinks.core.annotation.metric;

import org.jetlinks.core.annotation.Attr;
import org.jetlinks.core.annotation.Expands;
import org.jetlinks.core.monitor.metrics.MetricReason;

import java.lang.annotation.*;

import static java.lang.annotation.ElementType.*;

/**
 * 来源明确声明的原因限定，不自动推导结果。
 * 与 Counter、Gauge 等组合使用；不声明此注解表示该维度未知或不适用。
 *
 * @since 1.3.3
 */
@Documented
@Target({METHOD, FIELD, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Expands(key = Metric.KEY)
public @interface Reason {
    String KEY = "reason";

    @Attr(key = KEY)
    MetricReason value();
}
