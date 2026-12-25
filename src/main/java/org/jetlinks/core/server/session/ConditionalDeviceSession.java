package org.jetlinks.core.server.session;

import reactor.core.publisher.Mono;

import javax.annotation.Nullable;
import java.util.Objects;

/**
 * 需要按准入代际条件发布连接归属的会话。管理器在首次注册和连接信息重同步时调用本接口。
 * 实现必须在真实写入处核验条件；先检查后执行普通 online 不能提供同等保证。
 * 返回 false 或空表示拒绝本次发布，不允许管理器回退为无条件写入。
 * 错误应继续传播，成功后管理器才发布本地会话与注册事件。
 * 同设备、同代际包装通过 {@link #unwrap(DeviceSession)} 复用能力；子设备不能取得父设备的发布权。
 * 实现及其包装在一次注册/关闭期间必须保持设备和会话 ID 稳定，新代际应创建新的会话。
 */
public interface ConditionalDeviceSession extends DeviceSession {

    /**
     * 解析当前连接的条件发布者。普通会话和其他设备（如父设备）的发布者返回 null；
     * 同一设备但代际不一致属于无效包装，明确拒绝，不能降级为普通上线。
     */
    @Nullable
    static ConditionalDeviceSession unwrap(DeviceSession session) {
        if (!session.isWrapFrom(ConditionalDeviceSession.class)) return null;
        String deviceId = session.getDeviceId();
        String sessionId = session.getId();
        ConditionalDeviceSession target = session.unwrap(ConditionalDeviceSession.class);
        if (!Objects.equals(deviceId, target.getDeviceId())) return null;
        if (deviceId == null || deviceId.isEmpty() || sessionId == null || sessionId.isEmpty()
            || !Objects.equals(sessionId, target.getId())
            || !Objects.equals(deviceId, session.getDeviceId())
            || !Objects.equals(sessionId, session.getId())) {
            throw new IllegalStateException("conditional session identity changed during unwrapping");
        }
        return target;
    }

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
