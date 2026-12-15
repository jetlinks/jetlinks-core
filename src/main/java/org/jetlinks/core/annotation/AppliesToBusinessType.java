package org.jetlinks.core.annotation;

import org.jetlinks.core.metadata.MetadataSemantics;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 原对象的有效业务类型归属。多值默认满足任意一种。指定体系时，原生归属按声明核对，动态应用按生效的模型修订核对。 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.ANNOTATION_TYPE, ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
@AppliesTo
@Expands(key = MetadataSemantics.APPLIES_TO_KEY)
public @interface AppliesToBusinessType {
    enum Match { ANY, ALL }

    String[] value();
    Match match() default Match.ANY;
    String classificationScheme() default "";
}
