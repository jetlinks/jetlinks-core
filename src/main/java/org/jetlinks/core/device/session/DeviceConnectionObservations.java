package org.jetlinks.core.device.session;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import org.jetlinks.core.monitor.metrics.MetricSnapshot;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 连接值快照及本次会话服务发现的读取覆盖，不保存活连接、会话或跨请求缓存。 */
@Getter
@Schema(title = "设备连接批量观测结果")
public final class DeviceConnectionObservations implements Serializable {
    private static final long serialVersionUID = 1L;

    @Schema(title = "设备连接观测", description = "按设备ID关联连接；成功无会话或无观测能力时为空列表，失败节点不贡献部分结果")
    private final Map<String, List<Connection>> connections;
    @Schema(title = "请求节点", description = "本次订阅开始时确定的会话服务节点，包含本地节点")
    private final Set<String> requestedServerIds;
    @Schema(title = "失败节点", description = "读取失败或不支持批量观测的节点，必须属于请求节点")
    private final Set<String> failedServerIds;
    @Schema(title = "不完整设备", description = "节点成功返回但未能完整提供连接结果的设备，不影响其他设备的读取完整性")
    private final Set<String> incompleteDeviceIds;

    public DeviceConnectionObservations(Map<String, List<Connection>> connections, Set<String> requestedServerIds,
                                         Set<String> failedServerIds) {
        this(connections, requestedServerIds, failedServerIds, Set.of());
    }

    @JsonCreator
    public DeviceConnectionObservations(@JsonProperty("connections") Map<String, List<Connection>> connections,
                                         @JsonProperty("requestedServerIds") Set<String> requestedServerIds,
                                         @JsonProperty("failedServerIds") Set<String> failedServerIds,
                                         @JsonProperty("incompleteDeviceIds") Set<String> incompleteDeviceIds) {
        var copied = new LinkedHashMap<String, List<Connection>>();
        connections.forEach((id, values) -> copied.put(id, List.copyOf(values)));
        this.connections = Map.copyOf(copied);
        this.requestedServerIds = Set.copyOf(requestedServerIds);
        this.failedServerIds = Set.copyOf(failedServerIds);
        this.incompleteDeviceIds = Set.copyOf(incompleteDeviceIds);
        if (!this.requestedServerIds.containsAll(this.failedServerIds)) {
            throw new IllegalArgumentException("failed servers must belong to requested servers");
        }
    }

    @Schema(title = "读取是否完整", description = "请求节点非空且均成功返回，并且没有不完整设备；不证明集群拓扑完整")
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    public boolean isComplete() {
        return !requestedServerIds.isEmpty() && failedServerIds.isEmpty() && incompleteDeviceIds.isEmpty();
    }

    /** 单个设备的完整性独立判断；未知设备和节点失败均不能解释为成功空值。 */
    public boolean isComplete(String deviceId) {
        return !requestedServerIds.isEmpty() && failedServerIds.isEmpty()
            && connections.containsKey(deviceId) && !incompleteDeviceIds.contains(deviceId);
    }

    @Schema(title = "连接观测快照")
    public record Connection(
        @Schema(title = "来源节点", description = "连接所在的会话服务节点") String serverId,
        @Schema(title = "连接标识", description = "来源节点内的连接标识；跨节点以节点及实例身份区分") String connectionId,
        @Schema(title = "连接观测", description = "连接根视图的值快照，子来源各自保留实例身份；不携带运行对象") MetricSnapshot observation)
        implements Serializable {
        public Connection {
            Objects.requireNonNull(serverId, "serverId");
            Objects.requireNonNull(connectionId, "connectionId");
            Objects.requireNonNull(observation, "observation");
        }
    }
}
