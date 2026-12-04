package org.jetlinks.core.device.session;

import com.alibaba.fastjson.annotation.JSONField;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Getter;
import lombok.Setter;
import org.jetlinks.core.server.ConnectionMetricsInfo;
import org.jetlinks.core.server.session.ChildrenDeviceSession;
import org.jetlinks.core.server.session.DeviceSession;
import org.jetlinks.core.server.session.ClientConnectionSession;
import reactor.core.Scannable;

import java.io.Serial;
import java.io.Serializable;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.stream.Collectors;

@Getter
@Setter
public class DeviceSessionInfo implements Serializable {
    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * 设备ID
     */
    private String deviceId;

    /**
     * 服务节点ID
     */
    private String serverId;

    /**
     * 设备地址
     *
     * @see InetSocketAddress
     */
    private String address;

    /**
     * 连接时间
     */
    private long connectTime;

    /**
     * 最后一次通信时间
     */
    private long lastCommTime;

    /**
     * 通信协议
     *
     * @see org.jetlinks.core.message.codec.Transport
     */
    private String transport;

    /**
     * 上级设备ID,子设备时有效
     */
    private String parentDeviceId;

    /**
     * 等待处理的消息数量
     *
     * @since 1.3
     */
    private Long pendingMessages;

    /**
     * 连接信息
     */
    private List<DeviceConnectionInfo> connections;
    private org.jetlinks.core.server.ConnectionLifecycle connectionLifecycle;

    /**
     * 从本次连接明细按需派生汇总，不再次读取连接，也不保留已关闭连接的历史。
     * 汇总不参与 JSON 或字段序列化，接收端使用收到的 connections 计算，避免重复传输。
     * 连接未提供指标或快照不完整时为空；每次调用仅访问当前 DTO 中的快照。
     *
     * @see ConnectionMetricsInfo#aggregate(Iterable, java.util.function.Function)
     * @since 1.3.3
     */
    @JsonIgnore
    @JSONField(serialize = false, deserialize = false)
    public ConnectionMetricsInfo getMetrics() {
        return connections == null ? null : ConnectionMetricsInfo.aggregate(connections, DeviceConnectionInfo::getMetrics);
    }

    public static DeviceSessionInfo of(String serverId, DeviceSession session) {
        return of(serverId, session, DeviceConnectionInfo::of);
    }

    /** 显式读取连接观测；复用同次会话与连接遍历，不持有运行对象。 */
    public static DeviceSessionInfo of(String serverId, DeviceSession session,
                                       java.util.Collection<String> properties, boolean metadata) {
        return of(serverId, session, connection -> DeviceConnectionInfo.of(connection, properties, metadata));
    }

    private static DeviceSessionInfo of(String serverId, DeviceSession session,
                                        java.util.function.Function<org.jetlinks.core.server.ClientConnection, DeviceConnectionInfo> connectionMapper) {
        DeviceSessionInfo sessionInfo = new DeviceSessionInfo();
        sessionInfo.setServerId(serverId);
        sessionInfo.setAddress(session.getClientAddress().map(String::valueOf).orElse(null));
        sessionInfo.setConnectTime(session.connectTime());
        sessionInfo.setDeviceId(session.getDeviceId());

        //上一次通信时间
        sessionInfo.setLastCommTime(session.lastPingTime());
        if (null != session.getTransport()) {
            sessionInfo.setTransport(session.getTransport().getId());
        }
        //子设备
        if (session.isWrapFrom(ChildrenDeviceSession.class)) {
            sessionInfo.setParentDeviceId(session.unwrap(ChildrenDeviceSession.class).getParentDevice().getDeviceId());
        }
        if (session.isWrapFrom(Scannable.class)) {
            sessionInfo.pendingMessages = session
                .unwrap(Scannable.class)
                .scanOrDefault(Scannable.Attr.LARGE_BUFFERED, 0L);
        }

        if (session.isWrapFrom(ClientConnectionSession.class)) {
            sessionInfo.connectionLifecycle = session.unwrap(ClientConnectionSession.class).getConnectionLifecycle();
            sessionInfo.connections = session
                .unwrap(ClientConnectionSession.class)
                .getConnections()
                .stream()
                .map(connectionMapper)
                .collect(Collectors.toList());
        }

        return sessionInfo;
    }
}
