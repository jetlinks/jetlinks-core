package org.jetlinks.core.annotation.command;

import org.jetlinks.core.annotation.Attr;
import org.jetlinks.core.annotation.Expands;
import org.jetlinks.core.metadata.FunctionKind;
import org.jetlinks.core.metadata.MetadataSemantics;
import org.jetlinks.core.metadata.types.BooleanType;

import java.lang.annotation.*;

/**
 * 原类型主动公开的创建入口。仅用于无需目标实例的命令，不授予权限、幂等性或自动化资格。
 * 业务内部产生其他记录的副作用无需声明。
 */
@Documented
@Target({ElementType.METHOD, ElementType.ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@FunctionSemantics(FunctionKind.action)
@Expands(@Attr(key = MetadataSemantics.OBJECT_CREATE_KEY, type = BooleanType.ID, value = "true"))
public @interface ObjectCreate {
}
