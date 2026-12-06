package org.jetlinks.core.server;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import io.swagger.v3.oas.annotations.media.Schema;

/** Session-generation connection changes; a close is not necessarily a network failure. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Schema(title = "会话连接变化", description = "当前会话代际内的连接变化，不保留跨会话历史，关闭不必然表示网络失败")
public class ConnectionLifecycle {
    @Schema(title = "观测起点", description = "本代连接变化观测的epoch毫秒起点")
    private long observedSince;
    @Schema(title = "连接打开次数", description = "当前会话代际内记录的连接打开次数，不是物理建连尝试次数")
    private long opened;
    @Schema(title = "连接关闭次数", description = "当前会话代际内记录的连接关闭次数，不直接表示网络故障")
    private long closed;
    @Schema(title = "最近变化时间", description = "最近连接变化的epoch毫秒时间")
    private long lastChangeTime;
}
