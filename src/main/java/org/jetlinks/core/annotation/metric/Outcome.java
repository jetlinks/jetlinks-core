package org.jetlinks.core.annotation.metric;

import org.jetlinks.core.annotation.Attr;
import org.jetlinks.core.annotation.Expands;
import org.jetlinks.core.monitor.metrics.MetricOutcome;

import java.lang.annotation.*;

import static java.lang.annotation.ElementType.*;

/**
 * 被计量对象或事件的结果筛选条件，不是对当前对象的状态断言。
 * 与 Counter、Gauge 等组合使用；不声明此注解表示该维度未知或不适用。
 *
 * @since 1.3.3
 */
@Documented
@Target({METHOD, FIELD, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Expands(key = Metric.KEY)
public @interface Outcome {
    String KEY = "outcome";

    @Attr(key = KEY)
    MetricOutcome value();
}
