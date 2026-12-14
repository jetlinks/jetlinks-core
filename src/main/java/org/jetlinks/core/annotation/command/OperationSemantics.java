package org.jetlinks.core.annotation.command;

import org.jetlinks.core.annotation.Attr;
import org.jetlinks.core.annotation.Expands;
import org.jetlinks.core.metadata.MetadataSemantics;

import java.lang.annotation.Documented;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import static java.lang.annotation.ElementType.*;

/**
 * 原命令提供方对重复调用、结果核对和本次响应的承诺。仅在实际实现兑现时声明。
 * 操作身份由调用方生成，同一身份的重试必须保持原主体、目标和参数。
 * 查询结果的能力本身不授权重复执行。可组合在领域注解上。
 *
 * @see FunctionSemantics
 * @since 1.3.4
 */
@Documented
@Inherited
@Target({TYPE, METHOD, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Expands(key = MetadataSemantics.OPERATION_PROTOCOL_KEY, rejectConflicts = true)
public @interface OperationSemantics {

    /** 开启持久幂等或结果查询时，必须对应命令的真实输入。 */
    @Attr(key = "operationIdParameter", ignoreEmpty = true)
    String operationIdParameter() default "";

    /** 跨进程重启、并发重放及迟到请求仍能返回原结果，不重复产生业务效果。 */
    @Attr(key = "durableIdempotency")
    boolean durableIdempotency() default false;

    /** 同一来源按操作身份读取原结果的只读命令 ID。 */
    @Attr(key = "lookup", ignoreEmpty = true)
    String lookup() default "";

    /** accepted 仅代表受理，completed 表示本次原子调用完成。 */
    @Attr(key = "completion")
    Completion completion() default Completion.completed;

    /** value 返回原值，operation 返回包含状态的操作回执。 */
    @Attr(key = "resultMode")
    ResultMode resultMode() default ResultMode.value;

    /** 需要互斥的资源标识。 */
    @Attr(key = "resourceKey", ignoreEmpty = true)
    String resourceKey() default "";

    enum Completion { accepted, completed }

    enum ResultMode { value, operation }
}
