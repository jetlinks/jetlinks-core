package org.jetlinks.core.annotation.metric;

import org.jetlinks.core.annotation.Attr;
import org.jetlinks.core.annotation.Expands;
import org.jetlinks.core.monitor.metrics.MetricRole;

import java.lang.annotation.*;

import static java.lang.annotation.ElementType.*;

/**
 * 补充指标的测量角色，与 Counter、Gauge、Duration 等组合使用。
 * 仅声明元数据，不改变采样、聚合或故障判定。
 *
 * @since 1.3.3
 */
@Documented
@Target({METHOD, FIELD, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Expands(key = "metric")
public @interface Role {
    @Attr(key = "role")
    MetricRole value();
}
