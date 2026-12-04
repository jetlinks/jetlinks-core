package org.jetlinks.core.device.session;

import java.io.Serializable;
import java.util.List;

/**
 * 按原设备会话索引读取连接观测。properties 为连接根视图的投影（如 parser.inputBytes）。
 * null 读取全部值，空列表只发现身份；metadata 仅在显式请求时生成。
 * 不携带活对象、读取器、地址授权或报文；请求方继续负责设备资产权限。
 * @since 1.3.3
 */
public record DeviceSessionObservationRequest(String deviceId, List<String> properties,
                                              boolean metadata) implements Serializable {
    public DeviceSessionObservationRequest {
        properties = properties == null ? null : List.copyOf(properties);
    }
}
