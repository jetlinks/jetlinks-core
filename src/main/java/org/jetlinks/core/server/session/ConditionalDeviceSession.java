package org.jetlinks.core.server.session;

import reactor.core.publisher.Mono;

/**
 * 需要按准入代际条件发布连接归属的会话。管理器在首次注册和连接信息重同步时调用本接口。
 * 实现必须在真实写入处核验条件；先检查后执行普通 online 不能提供同等保证。
 * 返回 false 或空表示拒绝本次发布，不允许管理器回退为无条件写入。
 * 错误应继续传播，成功后管理器才发布本地会话与注册事件。
 * 管理器只识别会话对象自身实现的能力，不通过 isWrapFrom/unwrap 从父设备取得发布权限。
 * 同一设备的保活包装应使用 ConditionalKeepOnlineSession；子设备必须维护自己的连接归属。
 */
public interface ConditionalDeviceSession extends DeviceSession {

    /**
     * @param serverId 当前会话管理器节点 ID
     * @param onlineTime 大于 0 时为本次首个连接时间；-1 表示重同步且保留原连续在线起点
     * @return 条件写入是否成功
     */
    Mono<Boolean> publishConnection(String serverId, long onlineTime);

    /** 默认拒绝无条件离线；实现必须核验当前连接仍是此会话代际。 */
    default Mono<Boolean> unpublishConnection(String serverId, long offlineTime) {
        return Mono.just(false);
    }
}
