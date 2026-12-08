package org.jetlinks.core.annotation;

import org.jetlinks.core.metadata.MetadataSemantics;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.*;

/**
 * 声明原事实的半开有效区间，例如证书的 qualification 对应 issuedAt/expiresAt。
 * 与采样时间、质量和字段用途分别声明；不授予资格或承诺未来状态。
 *
 * @since 1.3.3
 * @see org.jetlinks.core.metadata.ValidityMapping
 */
@Documented
@Target({TYPE, FIELD, METHOD, PARAMETER, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Expands(key = MetadataSemantics.VALIDITY_KEY)
public @interface Validity {
    @Attr(key = MetadataSemantics.FROM_KEY)
    String from();

    @Attr(key = MetadataSemantics.TO_KEY, ignoreEmpty = true)
    String to() default "";

    @Attr(key = MetadataSemantics.OPEN_END_KEY)
    boolean openEnd() default false;
}
