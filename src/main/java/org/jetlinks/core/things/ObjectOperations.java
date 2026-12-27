package org.jetlinks.core.things;

import org.jetlinks.core.Wrapper;
import org.jetlinks.core.command.CommandSupport;
import org.jetlinks.core.command.UnsupportedCommandSupport;
import org.jetlinks.core.things.relation.PropertyOperation;
import org.jetlinks.core.things.relation.RelationOperation;
import reactor.core.publisher.Mono;

/**
 * 某一稳定 type/id 对象的轻量操作句柄，不要求 Thing 的配置和注册生命周期。
 * 取得句柄不证明对象存在或已授权。实现不得捕获一次调用的认证、观测或业务快照；
 * 读取与响应式命令在每次订阅时使用当前上下文，不主动订阅、阻塞或重试。
 *
 * @since 1.3.3
 * @see ThingMetadata
 * @see org.jetlinks.core.things.relation.RelationObject
 */
public interface ObjectOperations extends Wrapper {

    /** @return 不随句柄存续改变的对象类型，不是产品/模板模型 ID */
    String getType();

    /** @return 来源稳定实例 ID，不是关联目标 ID */
    String getId();

    /** 当前已选择的逻辑来源，未限定时为 null；不是服务节点或权限标识。 */
    default String getProviderId() {
        return null;
    }

    /**
     * 显式选择同一对象的逻辑能力来源。句柄不执行 I/O；
     * 该来源空值、拒绝或失败时不得改用另一来源。旧实现默认不支持来源路由。
     * @param providerId 提供方声明的稳定 ID
     * @return 仍绑定同一 type/id 的来源句柄
     */
    default ObjectOperations forProvider(String providerId) {
        if (providerId.equals(getProviderId())) return this;
        throw new UnsupportedOperationException("Unsupported object provider: " + providerId);
    }

    /**
     * 按订阅解析实例适用模型，不修改来源共享模型。
     *
     * @return 模型；空仅表示未提供模型，解析/服务失败必须保留
     */
    Mono<? extends ThingMetadata> getMetadata();

    /** @return 非空属性句柄；取得句柄不执行 I/O，读取沿用来源路径及空值契约 */
    PropertyOperation properties();

    /**
     * @param reverse false 导航规范出边，true 导航入边
     * @return 非空关系句柄，实际读取返回另一端对象；不支持能力不能冒充空结果
     */
    RelationOperation relations(boolean reverse);

    /** @return 规范出边的操作句柄 */
    default RelationOperation relations() {
        return relations(false);
    }

    /**
     * 为一次调用解析原命令支持。复合来源应在订阅内选择一个实际处理器，
     * 使模型检查、命令创建与执行共用该选择。结果不能跨调用缓存。
     *
     * @param providerId 指定的逻辑来源，为空时由对象按命令选择
     * @param commandId 原命令 ID
     * @return 当前订阅的命令支持，取得句柄不授予执行权限
     */
    default Mono<CommandSupport> resolveCommand(String providerId, String commandId) {
        return Mono.fromSupplier(() -> (providerId == null ? this : forProvider(providerId)).commands());
    }

    /**
     * 同步取得非空命令句柄；功能发现不授予执行权限。
     * 默认没有命令，创建/执行明确失败；来源可返回绑定实例的原 CommandSupport。
     *
     * @return 原命令能力，不执行 I/O，不增加自动重试
     */
    default CommandSupport commands() {
        return UnsupportedCommandSupport.INSTANCE;
    }
}
