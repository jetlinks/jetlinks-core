package org.jetlinks.core.annotation;

import java.lang.annotation.*;

/**
 * 声明可按参与对象查找的配置。来源标识配置的权威目录，不代表事件来源。
 */
@Documented
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface ObjectMapping {
    String source();

    /** 未指定时沿用实体声明的对象类型。 */
    String ownerType() default "";

    /** 在执行字段上描述对象的用途。词义由配置类型限定。 */
    @Documented
    @Target({ElementType.FIELD, ElementType.RECORD_COMPONENT})
    @Retention(RetentionPolicy.RUNTIME)
    @interface Role {
        String value();
    }
}
