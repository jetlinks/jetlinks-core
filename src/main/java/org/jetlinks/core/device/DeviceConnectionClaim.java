package org.jetlinks.core.device;

import lombok.*;
import java.io.Serializable;

/** 存储在设备既有配置中的短期连接发布权；到期只允许新声明替换，不能据此发布在线。 */
@Getter @Setter @NoArgsConstructor @AllArgsConstructor
public class DeviceConnectionClaim implements Serializable {
    private static final long serialVersionUID = 1L;
    private String serverId;
    private String token;
    private String sessionId;
    private long expiresAt;
}
