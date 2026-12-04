package org.jetlinks.core.device.session;

import lombok.Getter;
import lombok.Setter;
import org.jetlinks.core.server.ClientConnection;
import org.jetlinks.core.server.ConnectionMetrics;
import org.jetlinks.core.server.ConnectionMetricsInfo;
import org.jetlinks.core.monitor.metrics.MetricSnapshot;
import com.fasterxml.jackson.annotation.JsonInclude;
import reactor.core.Scannable;

import java.net.InetSocketAddress;
import java.util.Collection;

@Getter
@Setter
public class DeviceConnectionInfo {

    /**
     * 连接ID
     */
    private String id;

    /**
     * 设备地址
     *
     * @see InetSocketAddress
     */
    private String address;

    /**
     * 等待处理的消息数量
     *
     * @since 1.3
     */
    private Long pendingMessages;

    /**
     * 监控指标
     */
    private ConnectionMetricsInfo metrics;

    /**
     * 此连接实例的临时观测，可能由多个逻辑设备共享，不是设备终身累计。
     * 仅显式观测查询填充；旧快照不增加采样开销。null 表示来源不支持。
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private MetricSnapshot observation;

    public static DeviceConnectionInfo of(ClientConnection connection, Collection<String> properties,
                                          boolean metadata) {
        DeviceConnectionInfo info = of(connection);
        var observation = connection.observation();
        if (observation != null) info.observation = observation.sample(info.id, properties, metadata);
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
