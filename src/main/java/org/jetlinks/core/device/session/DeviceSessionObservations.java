package org.jetlinks.core.device.session;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import lombok.Getter;
import org.jetlinks.core.monitor.metrics.MetricSnapshot;
import org.jetlinks.core.server.ConnectionMetricsInfo;

import java.io.Serializable;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** 会话事实、连接值快照及本次服务发现的读取覆盖，不保存活连接、会话或跨请求缓存。 */
@Getter
@Schema(title = "设备会话批量观测结果")
public final class DeviceSessionObservations implements Serializable {
    private static final long serialVersionUID = 1L;

    @Schema(title = "设备会话观测", description = "按设备ID关联已加载会话；成功无会话时为空列表，失败节点不贡献部分结果")
    private final Map<String, List<Session>> sessions;
    @Schema(title = "请求节点", description = "本次订阅开始时确定的会话服务节点，包含本地节点")
    private final Set<String> requestedServerIds;
    @Schema(title = "失败节点", description = "读取失败或不支持批量观测的节点，必须属于请求节点")
    private final Set<String> failedServerIds;
    @Schema(title = "不完整设备", description = "节点成功返回但未能完整提供连接结果的设备，不影响其他设备的读取完整性")
    private final Set<String> incompleteDeviceIds;

    public DeviceSessionObservations(Map<String, List<Session>> sessions, Set<String> requestedServerIds,
                                     Set<String> failedServerIds) {
        this(sessions, requestedServerIds, failedServerIds, Set.of());
    }

    @JsonCreator
    public DeviceSessionObservations(@JsonProperty("sessions") Map<String, List<Session>> sessions,
                                     @JsonProperty("requestedServerIds") Set<String> requestedServerIds,
                                     @JsonProperty("failedServerIds") Set<String> failedServerIds,
                                     @JsonProperty("incompleteDeviceIds") Set<String> incompleteDeviceIds) {
        var copied = new LinkedHashMap<String, List<Session>>();
        sessions.forEach((id, values) -> copied.put(id, List.copyOf(values)));
        this.sessions = Map.copyOf(copied);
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
            && sessions.containsKey(deviceId) && !incompleteDeviceIds.contains(deviceId);
    }

    /** 统计未投影时返回null；成功无会话时返回零计数，覆盖由本次统一读取提供。 */
    public DeviceSessionStatistics statistics(String deviceId) {
        var values = sessions.get(deviceId);
        if (values == null || values.stream().anyMatch(value -> value.statistics() == null)) return null;
        return DeviceSessionStatistics.aggregate(values.stream().map(Session::statistics).toList())
            .withCoverage(requestedServerIds, failedServerIds, isComplete(deviceId));
    }

    @Schema(title = "设备会话观测")
    public record Session(
        @Schema(title = "会话标识", description = "来源提供的会话身份，不是连接或解析器实例标识") String sessionId,
        @Schema(title = "来源节点", description = "会话所在的服务节点") String serverId,
        @Schema(title = "会话是否存活", description = "本次读取的会话状态，不触发网络探测") boolean alive,
        @Schema(title = "会话统计", description = "仅请求statistics时提供，未投影字段不作为已读取事实", nullable = true) DeviceSessionStatistics statistics,
        @Schema(title = "关联连接观测", description = "保留各连接及子来源的实例身份；未请求连接观测时为空") List<Connection> connections)
        implements Serializable {
        public Session { connections = List.copyOf(connections); }
    }

    @Schema(title = "连接观测快照")
    public record Connection(
        @Schema(title = "来源节点", description = "连接所在的会话服务节点") String serverId,
        @Schema(title = "连接标识", description = "来源节点内的连接标识；跨节点以节点及实例身份区分") String connectionId,
        @Schema(title = "连接观测", description = "可选连接根视图的值快照，子来源各自保留实例身份；不携带运行对象", nullable = true) MetricSnapshot observation,
        @Schema(title = "固定连接统计", description = "同次捕获的固定统计，仅解释请求投影中的字段；null或available=false表示未知，不能补零", nullable = true) ConnectionMetricsInfo metrics,
        @Schema(title = "固定计数实例", description = "固定统计owner的稳定身份，跨节点结合serverId使用；旧来源为空时不能建立速率或累计差值基线", nullable = true) String instanceId,
        @Schema(title = "固定统计采样时间", description = "本次固定统计捕获的epoch毫秒时间；未读取或没有来源时为空，不代表跨节点一致时刻", nullable = true) Long sampledAt)
        implements Serializable {
        /** 保留已发布的仅子观测构造器；新固定统计字段保持未知。 */
        public Connection(String serverId, String connectionId, MetricSnapshot observation) {
            this(serverId, connectionId, Objects.requireNonNull(observation, "observation"), null, null, null);
        }

        public Connection {
            Objects.requireNonNull(serverId, "serverId");
            Objects.requireNonNull(connectionId, "connectionId");
        }
    }
}
