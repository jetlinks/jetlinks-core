package org.jetlinks.core.device.session;

import lombok.Getter;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.List;
import java.util.Set;

/**
 * 一次指定设备的会话读取结果及节点覆盖信息，由查询端在本次订阅内组装。
 * 成功返回空会话与读取失败明确区分；完整只表示本次已发现的会话服务均成功响应，
 * 不保证集群拓扑发现完整或各节点处于同一时刻，也不保存跨请求状态。
 *
 * @see DeviceSessionManager#getDeviceSessionSnapshot(String)
 * @since 1.3.3
 */
@Getter
@Schema(title = "设备会话读取结果", description = "成功返回的会话及本次已发现节点的读取覆盖，不是集群事务快照")
public final class DeviceSessionReadResult {
    @Schema(title = "设备会话", description = "成功节点返回的快照；失败节点的部分输出不保留")
    private final List<DeviceSessionInfo> sessions;
    @Schema(title = "请求节点", description = "本次订阅开始时确定的节点集合，包含本地节点")
    private final Set<String> requestedServerIds;
    @Schema(title = "失败节点", description = "未成功完成读取的节点，是requestedServerIds的子集；不支持观测的旧节点也不可视为成功零值")
    private final Set<String> failedServerIds;
    @Schema(title = "覆盖是否已知", description = "是否能够证明本次请求的节点覆盖；旧实现可返回会话但覆盖仍未知")
    private final boolean coverageKnown;

    /**
     * @param sessions 成功节点返回的快照；失败节点不得贡献部分会话
     * @param requestedServerIds 本次订阅开始时确定的节点集合，包含本地节点
     * @param failedServerIds 未成功完成读取的节点，必须属于请求集合
     * @param coverageKnown 是否能够证明请求覆盖；旧实现默认不能证明
     */
    public DeviceSessionReadResult(List<DeviceSessionInfo> sessions, Set<String> requestedServerIds,
                                   Set<String> failedServerIds, boolean coverageKnown) {
        this.sessions = List.copyOf(sessions);
        this.requestedServerIds = Set.copyOf(requestedServerIds);
        this.failedServerIds = Set.copyOf(failedServerIds);
        this.coverageKnown = coverageKnown;
        if (!this.requestedServerIds.containsAll(this.failedServerIds)) {
            throw new IllegalArgumentException("failed servers must belong to requested servers");
        }
    }

    /** 覆盖未知或未读取任何节点时，不将空结果解释成完整离线。 */
    @Schema(title = "读取是否完整", description = "覆盖已知、请求节点非空且没有失败节点；只针对本次已发现的服务，不证明拓扑发现完整")
    public boolean isComplete() {
        return coverageKnown && !requestedServerIds.isEmpty() && failedServerIds.isEmpty();
    }

    /** 外部旧实现可以提供会话，但不能据此声称所有节点读取成功。 */
    public static DeviceSessionReadResult unknown(List<DeviceSessionInfo> sessions) {
        return new DeviceSessionReadResult(sessions, Set.of(), Set.of(), false);
    }
}
