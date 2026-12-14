package org.jetlinks.core.annotation;

import org.jetlinks.core.metadata.Metadata;

import java.lang.annotation.*;

import static java.lang.annotation.ElementType.*;

/**
 * 使用注解来定义扩展信息,在实体属性,get方法参数上使用.
 * <p>
 * 业务本体语义必须使用 SemanticRole、SemanticTypes、Observation 等统一注解，禁止直接拼写语义键。
 * 本注解用于通用注解的底层编码及非语义自定义选项；业务组合注解同样复用已有的语义注解。
 *
 * @author zhouhao
 * @see Metadata#getExpands()
 * @see org.jetlinks.core.annotation.ui.Selector
 * @since 1.2.3
 */
@Target({ANNOTATION_TYPE, TYPE, FIELD, METHOD, PARAMETER})
@Retention(RetentionPolicy.RUNTIME)
@Inherited
@Repeatable(Expands.List.class)
public @interface Expands {

    /**
     * 扩展信息的key,用于区分不同的扩展信息,如果为空则平铺到expands中
     *
     * @return key
     * @see Metadata#getExpand(String)
     */
    String key() default "";

    /**
     * 扩展信息的值
     *
     * @return value
     */
    Attr[] value() default {};

    /** 同一声明层的命名空间必须一致，子类重写仍按层级整体覆盖。 */
    boolean rejectConflicts() default false;


    @Target({ANNOTATION_TYPE, FIELD, METHOD, PARAMETER})
    @Retention(RetentionPolicy.RUNTIME)
    @Inherited
    @Documented
    @interface List {
        Expands[] value();
    }
}
