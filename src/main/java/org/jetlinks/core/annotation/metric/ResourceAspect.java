package org.jetlinks.core.annotation.metric;

import org.jetlinks.core.annotation.Attr;
import org.jetlinks.core.annotation.Expands;
import org.jetlinks.core.monitor.metrics.MetricResourceAspect;

import java.lang.annotation.*;

import static java.lang.annotation.ElementType.*;

/**
 * 被测资源的度量方面，资源身份、单位及分母仍由属性契约说明。
 * 与 Counter、Gauge 等组合使用；不声明此注解表示该维度未知或不适用。
 *
 * @since 1.3.3
 */
@Documented
@Target({METHOD, FIELD, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Expands(key = Metric.KEY)
public @interface ResourceAspect {
    String KEY = "resourceAspect";

    @Attr(key = KEY)
    MetricResourceAspect value();
}
