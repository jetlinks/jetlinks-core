package org.jetlinks.core.device.session;

import lombok.Getter;
import lombok.Setter;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jetlinks.core.server.ClientConnection;
import org.jetlinks.core.server.ConnectionMetrics;
import org.jetlinks.core.server.ConnectionMetricsInfo;
import reactor.core.Scannable;

import java.net.InetSocketAddress;
import java.util.Collection;

@Getter
@Setter
@Schema(title = "设备关联连接", description = "设备会话引用的连接明细；同一连接可由多个逻辑设备共享")
public class DeviceConnectionInfo {

    /**
     * 连接ID
     */
    @Schema(title = "连接ID", description = "当前来源提供的连接身份，不是设备ID或观测实例标识")
    private String id;

    /**
     * 设备地址
     *
     * @see InetSocketAddress
     */
    @Schema(title = "连接地址", description = "来源提供的对端地址，无法获取时为unknown")
    private String address;

    /**
     * 等待处理的消息数量
     *
     * @since 1.3
     */
    @Schema(title = "待处理消息数", description = "连接扫描提供的等待处理数量，与parser缓冲字节数不同")
    private Long pendingMessages;

    /**
     * 监控指标
     */
    @Schema(title = "连接指标", description = "固定统计与可选observation统一返回；仅有观测时available=false，完全未支持时为空")
    private ConnectionMetricsInfo metrics;

    public static DeviceConnectionInfo of(ClientConnection connection, Collection<String> properties,
                                          boolean metadata) {
        DeviceConnectionInfo info = of(connection);
        var observation = connection.observation();
        if (observation != null) {
            if (info.metrics == null) {
                info.metrics = new ConnectionMetricsInfo();
                info.metrics.setAvailable(false);
            }
            // toInfo() 可复用快照，附加观测不得回写来源，污染后续普通读取。
            info.metrics = info.metrics.withObservation(observation.sample(info.id, properties, metadata));
        }
        return info;
    }

    public static DeviceConnectionInfo of(ClientConnection connection) {
        DeviceConnectionInfo info = new DeviceConnectionInfo();
        info.setAddress(connection.address() == null ? "unknown" : connection.address().toString());
        info.setPendingMessages(connection.scanOrDefault(Scannable.Attr.LARGE_BUFFERED, 0L));
        ConnectionMetrics connectionMetrics = connection.metrics();
        if (connectionMetrics != null) {
            info.setMetrics(connectionMetrics.toInfo());
        }
        info.id = connection.id();
        return info;
    }

}
