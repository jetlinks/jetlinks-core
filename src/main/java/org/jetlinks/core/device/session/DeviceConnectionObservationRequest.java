package org.jetlinks.core.device.session;

import io.swagger.v3.oas.annotations.media.Schema;

import java.io.Serializable;
import java.util.List;

/** 按已加载会话批量读取连接观测；调用方负责设备资产授权，不触发会话加载或连接探测。 */
@Schema(title = "设备连接批量观测请求")
public record DeviceConnectionObservationRequest(
    @Schema(title = "设备ID列表", description = "沿原会话索引读取的设备，最多100个；成功无会话时保留空连接列表") List<String> deviceIds,
    @Schema(title = "指标投影", description = "相对于连接根视图的路径；null读取全部值，空列表只保留实例身份") List<String> properties,
    @Schema(title = "附带指标描述", description = "仅显式true时生成元数据；不改变读取范围或资产权限", defaultValue = "false") boolean metadata)
    implements Serializable {

    /** 限制一次会话索引读取与节点响应的规模；对象查询声明复用此上限。 */
    public static final int MAX_DEVICE_IDS = 100;

    public DeviceConnectionObservationRequest {
        validateIds(deviceIds);
        deviceIds = List.copyOf(deviceIds);
        properties = properties == null ? null : List.copyOf(properties);
    }

    /** RPC边界再次校验，不能依赖反序列化一定调用构造器。 */
    public void validate() {
        validateIds(deviceIds);
    }

    private static void validateIds(List<String> ids) {
        if (ids == null || ids.isEmpty() || ids.size() > MAX_DEVICE_IDS
            || ids.stream().anyMatch(id -> id == null || id.isBlank())) {
            throw new IllegalArgumentException("invalid device connection observation batch");
        }
    }
}
