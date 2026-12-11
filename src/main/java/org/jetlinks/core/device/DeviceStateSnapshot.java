package org.jetlinks.core.device;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.io.Serializable;

/** 平台当前状态与连续生效起点；起点未知时不以读取时间补造。 */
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
}
