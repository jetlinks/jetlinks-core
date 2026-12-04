package org.jetlinks.core.device.session;

import io.swagger.v3.oas.annotations.media.Schema;
import java.io.Serializable;
import java.util.List;

/**
 * 按原设备会话索引读取连接观测。properties 为连接根视图的投影（如 parser.inputBytes）。
 * null 读取全部值，空列表只发现身份；metadata 仅在显式请求时生成。
 * 不携带活对象、读取器、地址授权或报文；请求方继续负责设备资产权限。
 * @since 1.3.3
 */
@Schema(title = "设备会话观测请求")
public record DeviceSessionObservationRequest(
    @Schema(title = "设备ID", description = "沿原设备会话索引读取，调用方继续负责设备资产授权") String deviceId,
    @Schema(title = "指标投影", description = "相对于连接根视图的路径，如parser.inputBytes；null读取全部值，空列表不读取指标值") List<String> properties,
    @Schema(title = "附带指标描述", description = "仅true时生成元数据；不改变设备授权或节点覆盖", defaultValue = "false") boolean metadata) implements Serializable {
    public DeviceSessionObservationRequest {
        properties = properties == null ? null : List.copyOf(properties);
    }
}
