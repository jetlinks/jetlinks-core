package org.jetlinks.core.annotation;

import org.jetlinks.core.metadata.MetadataSemantics;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.*;

/**
 * 数值性质的开放词汇，例如 nominal、observed、forecast、demand。
 * 词义由来源维护；同概念/单位但性质不同的值不能自动替换。
 *
 * @since 1.3.3
 */
@Documented
@Target({TYPE, FIELD, METHOD, PARAMETER, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Expands
public @interface ValueKind {
    @Attr(key = MetadataSemantics.VALUE_KIND_KEY)
    String value();
}
