package org.jetlinks.core.annotation;

import org.jetlinks.core.metadata.MetadataSemantics;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 根据原对象的直接属性限定适用范围。属性及操作须由原对象明确开放，值按属性类型解释。 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.ANNOTATION_TYPE, ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
@AppliesTo
@Expands(key = MetadataSemantics.APPLIES_TO_KEY)
public @interface AppliesToProperty {
    String property();
    String operator() default "eq";
    String[] value();
}
