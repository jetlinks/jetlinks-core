package org.jetlinks.core.device.session;

import io.swagger.v3.oas.annotations.media.Schema;

import java.io.Serializable;
import java.util.List;

/** 按已加载会话批量读取会话事实与关联连接观测；调用方负责设备资产授权，不触发会话加载或连接探测。 */
@Schema(title = "设备会话批量观测请求")
public record DeviceSessionObservationBatchRequest(
    @Schema(title = "设备ID列表", description = "沿原会话索引读取的设备，最多100个；成功无会话时保留空会话列表") List<String> deviceIds,
    @Schema(title = "指标投影", description = "statistics选择会话及固定统计，connections.metrics选择逐连接固定统计，其余connections路径选择子观测；null全量，空列表仅会话身份") List<String> properties,
    @Schema(title = "附带指标描述", description = "仅显式true时生成元数据；不改变读取范围或资产权限", defaultValue = "false") boolean metadata)
    implements Serializable {

    /** 限制一次会话索引读取与节点响应的规模；对象查询声明复用此上限。 */
    public static final int MAX_DEVICE_IDS = 100;

    public DeviceSessionObservationBatchRequest {
        validateIds(deviceIds);
        deviceIds = List.copyOf(deviceIds);
        properties = properties == null ? null : List.copyOf(properties);
    }

    /** 统计投影相对于DeviceSessionStatistics；null读取完整统计。 */
    public List<String> statistics() { return project("statistics"); }

    /** 连接投影相对于连接根；metrics路径选择固定统计，其余路径选择可选对象观测。 */
    public List<String> connections() { return project("connections"); }

    /** 固定连接投影相对于ConnectionMetricsInfo，未选择时为空。 */
    public List<String> connectionMetrics() { return project("connections.metrics"); }

    private List<String> project(String scope) {
        if (properties == null || properties.stream().anyMatch(id -> id.equals(scope) || scope.startsWith(id + "."))) return null;
        return properties.stream().filter(id -> id.startsWith(scope + "."))
            .map(id -> id.substring(scope.length() + 1)).toList();
    }

    public boolean includes(String scope) {
        return properties == null || properties.stream().anyMatch(id -> id.equals(scope) || id.startsWith(scope + ".") || scope.startsWith(id + "."));
    }

    /** RPC边界再次校验，不能依赖反序列化一定调用构造器。 */
    public void validate() {
        validateIds(deviceIds);
    }

    private static void validateIds(List<String> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_DEVICE_IDS
            || ids.stream().anyMatch(id -> id == null || id.isBlank())) {
            throw new IllegalArgumentException("invalid device session observation batch");
        }
    }
}
