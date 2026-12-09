package org.jetlinks.core.device;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;

/** 平台当前连接状态的完整事实；起点未知时不以读取时间补造。 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class DeviceStateSnapshot implements Serializable {
    private static final long serialVersionUID = 1L;

    private byte state;
    private Long valueSince;
    private long timestamp;
    private long revision;
    private String connectionServerId;
    private String sessionId;
    private long sessionTimestamp;
    private long sessionRevision;

    public DeviceStateSnapshot(byte state, Long valueSince, long timestamp, long revision,
                               String connectionServerId, String sessionId, long sessionTimestamp) {
        this(state, valueSince, timestamp, revision, connectionServerId, sessionId, sessionTimestamp, 0);
    }

    public DeviceStateSnapshot(byte state, Long valueSince, long timestamp, long revision,
                               String connectionServerId, String sessionId) {
        this(state, valueSince, timestamp, revision, connectionServerId, sessionId, 0);
    }
}
