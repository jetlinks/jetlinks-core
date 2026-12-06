package org.jetlinks.core.server;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.With;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jetlinks.core.monitor.metrics.MetricSnapshot;
import io.swagger.v3.oas.annotations.media.Schema;

import java.util.Objects;
import java.util.function.Function;

/**
 * 单连接或同次读取中多个连接的度量快照。
 * 汇总只使用已有快照，不保存连接历史；各字段为弱一致读取。
 *
 * @author zhouhao
 * @since 1.2.1
 */
@Getter
@Setter
@AllArgsConstructor
@NoArgsConstructor
@Schema(title = "连接指标快照", description = "单连接或同次读取的连接汇总；固定统计与可选对象观测的可用性分别判断")
public class ConnectionMetricsInfo implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    /** 按投影读取固定指标；确认统计保留原始样本/桶，由既有聚合规则计算。 */
    public static ConnectionMetricsInfo capture(ConnectionMetrics source, java.util.Collection<String> properties) {
        if (source == null) return null;
        if (properties == null || properties.stream().anyMatch(id -> id.startsWith("ack"))) return source.toInfo();
        var selected = properties.stream().map(id -> "writeBytes".equals(id) ? "writtenBytes" : id).toList();
        var values = org.jetlinks.core.monitor.metrics.MetricSet.of(ConnectionMetrics.class).read(source, selected);
        var fields = new java.util.LinkedHashMap<String, Object>();
        boolean available = true;
        for (var entry : values.entrySet()) {
            available &= entry.getValue().available();
            if (entry.getValue().available()) fields.put("writtenBytes".equals(entry.getKey()) ? "writeBytes" : entry.getKey(), entry.getValue().value());
        }
        var info = org.hswebframework.web.bean.FastBeanCopier.copy(fields, new ConnectionMetricsInfo());
        info.available = available;
        return info;
    }

    /**
     * 总读取字节数
     */
    @Schema(title = "接收字节数", description = "累计接收的传输字节，单位字节；available=false时不可用")
    private long readBytes;

    /**
     * 总发送字节数
     */
    @Schema(title = "发送字节数", description = "累计提交给传输层的字节，不代表对端已处理；available=false时不可用")
    private long writeBytes;

    /**
     * 连接建立的时间戳(ms)
     */
    @Schema(title = "连接建立时间", description = "epoch毫秒；汇总为最早的连接建立时间")
    private long connectTime;

    /**
     * 最后一次通信的时间戳(ms)
     */
    @Schema(title = "最近通信时间", description = "epoch毫秒；汇总为各连接最近通信时间的最大值")
    private long lastCommTime;

    /** 汇总中最新的连接实例建立时间；单连接未单独设置时使用 connectTime。 */
    @Schema(title = "最新连接建立时间", description = "epoch毫秒；单连接未单独设置时沿用connectTime")
    private Long latestConnectTime;

    /** 汇总中最早的最后通信时间；单连接未单独设置时使用 lastCommTime。 */
    @Schema(title = "最早最近通信时间", description = "epoch毫秒；汇总为各连接最近通信时间的最小值")
    private Long earliestLastCommTime;

    /**
     * 总消息吞吐量
     */
    @Schema(title = "接收消息数", description = "累计完成解码的协议消息数，TCP输入片段不作为消息")
    private long totalMessages;

    /**
     * 待处理的消息数
     */
    @Schema(title = "待完成请求数", description = "已经提交但尚未结束的请求，包括传输等待和对端响应等待")
    private long pendingMessages;

    /**
     * 已丢弃的消息数
     */
    @Schema(title = "丢弃消息数", description = "传输或协议层明确丢弃的消息，不等于parser丢弃字节或丢包数量")
    private long droppedMessages;

    /** 接收解码错误累计，未支持时为空。 */
    @Schema(title = "解码失败数", description = "接收后的协议解码失败累计；未支持时为空")
    private Long readErrors;

    /** 未分类的传输异常累计，与读写失败不作为独立故障数相加。 */
    @Schema(title = "传输错误数", description = "未分类的传输异常累计，可能与读写或请求失败重叠；未支持时为空")
    private Long transportErrors;

    /** 本地传输写入成功次数，不代表设备执行成功。 */
    @Schema(title = "写入成功数", description = "本地传输写入成功累计，不代表设备执行成功；未支持时为空")
    private Long writeSuccesses;

    /** 本地传输写入失败次数。 */
    @Schema(title = "写入失败数", description = "本地传输写入失败累计；未支持时为空")
    private Long writeErrors;

    /** 协议请求失败累计，包括确认超时/拒绝；不能与写入或传输错误直接相加。 */
    @Schema(title = "请求失败数", description = "通信请求失败累计，含确认超时或拒绝，不能与传输错误直接相加；未支持时为空")
    private Long requestErrors;

    /** 本连接已完成的对端确认次数，不含无确认语义的发送。 */
    @Schema(title = "成功确认次数", description = "成功完成对端确认的原始样本数，不含无确认语义的发送；未支持时为空")
    private Long ackCount;

    /** 等待对端确认超时次数。 */
    @Schema(title = "确认超时次数", description = "等待对端确认超时的累计次数；未支持时为空")
    private Long ackTimeouts;

    /** 成功确认累计耗时，单位秒；包含本地提交及对端处理。 */
    @Schema(title = "确认累计耗时", description = "成功确认累计耗时，单位秒；与ackCount共同用于跨连接加权")
    private Double ackTotalDuration;

    /** 成功确认平均耗时，单位秒。原始样本数和总耗时用于跨连接加权。 */
    @Schema(title = "平均确认耗时", description = "单位秒；按成功确认样本数加权，无成功样本时为空")
    private Double ackAverageDuration;

    /** 协议可提供的确认耗时P95；默认无分布时保持为空。 */
    @Schema(title = "确认耗时P95", description = "单位秒；固定桶估算上界，未启用分布或无样本时为空，不能平均各连接P95")
    private Double ackDurationP95;

    /** 成功确认最大耗时，单位秒。 */
    @Schema(title = "最大确认耗时", description = "成功确认最大耗时，单位秒；不是网络RTT或固定窗口峰值")
    private Double ackMaxDuration;

    /** 最近一次成功确认耗时，单位秒；多个有确认样本的快照无法确定全局先后时为空。 */
    @Schema(title = "最近确认耗时", description = "单位秒；多连接有样本且无法确定先后时为空")
    private Double ackLastDuration;

    /** 可选分布统计启用起点，epoch 毫秒；汇总时各分布起点不一致则为空。 */
    @Schema(title = "确认耗时分布起点", description = "epoch毫秒；未启用分布或汇总起点不一致时为空")
    private Long ackDurationObservationStart;

    /** 成功确认耗时固定桶计数，读取时生成；无能力时为空。 */
    @Schema(title = "确认耗时桶计数", description = "成功确认耗时的固定独立桶计数，不是累计桶；未启用或不完整时为空")
    private long[] ackDurationBuckets;

    /** 当前活动物理连接数；未支持或汇总缺少该能力时为空。 */
    @Schema(title = "活动物理连接数", description = "当前已建立且未关闭的物理连接数量；未支持或汇总不完整时为空")
    private Long activeConnections;

    /** 累计物理建连尝试数，未支持时为空。 */
    @Schema(title = "物理建连尝试数", description = "累计开始的物理建连次数，不代表协议握手成功；未支持时为空")
    private Long connectAttempts;

    /** 累计物理建连失败数，未支持时为空。 */
    @Schema(title = "物理建连失败数", description = "累计失败的物理建连次数；未支持时为空")
    private Long connectFailures;

    /** 固定连接统计是否可用；只有观测时为 false，旧快照未声明时默认为 true。 */
    @Schema(title = "固定连接统计可用", description = "false表示只有观测、固定统计不可用，此时不得把默认数值当作已采样的零；旧载荷未声明时默认true", defaultValue = "true")
    private boolean available = true;

    /** 连接实例的可选观测；仅显式查询填充，不代表设备终身累计。 */
    @With
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @Schema(title = "连接对象观测", description = "仅显式查询填充的实例快照，可含parser子视图；为空不代表指标值为零，连接累计不能归因到每台设备")
    private MetricSnapshot observation;

    public Double getAckDurationP95() {
        return ackDurationBuckets == null ? ackDurationP95
            : ConnectionMetricsSupport.ackDurationPercentile(ackDurationBuckets, 0.95, ackMaxDuration);
    }

    public Double getAckAverageDuration() {
        if (ackCount != null && ackCount > 0 && ackTotalDuration != null) {
            return ackTotalDuration / ackCount;
        }
        return ackAverageDuration;
    }

    @Schema(title = "确认耗时分布样本数", description = "从固定桶计数求和；未启用分布时为空，零表示已观测但没有样本")
    public Long getAckDurationSampleCount() {
        if (ackDurationBuckets == null) return null;
        long count = 0;
        for (long value : ackDurationBuckets) count += value;
        return count;
    }

    public long getLatestConnectTime() {
        return latestConnectTime == null ? connectTime : latestConnectTime;
    }

    public long getEarliestLastCommTime() {
        return earliestLastCommTime == null ? lastCommTime : earliestLastCommTime;
    }

    /**
     * 单次遍历汇总连接或会话快照，不再次访问连接，也不注册常驻监控状态。
     * 缺少任一快照时返回空值，缺少可选字段时仅保留仍完整的指标。
     * 确认耗时只使用支持确认的连接，按样本数加权；P95 必须先合桶。
     * 时间边界表示实例的新旧及通信差异，不代表物理重连次数或网络故障。
     * 单连接保留已有观测，多连接不合并观测树；固定统计不完整时不输出部分和。
     *
     * @param snapshots 同次读取的快照集合
     * @param metrics 获取对应连接指标，不应产生 I/O 或修改源快照
     * @return 汇总快照；集合为空或存在缺失快照时返回 null
     * @since 1.3.3
     */
    public static <T> ConnectionMetricsInfo aggregate(Iterable<T> snapshots,
                                                     Function<? super T, ConnectionMetricsInfo> metrics) {
        ConnectionMetricsInfo result = null;
        boolean sampled = false;
        boolean completeDistribution = true;
        boolean available = true;
        int snapshotCount = 0;
        MetricSnapshot singleObservation = null;
        for (T snapshot : snapshots) {
            ConnectionMetricsInfo current = metrics.apply(snapshot);
            if (current == null) {
                return null;
            }
            snapshotCount++;
            singleObservation = snapshotCount == 1 ? current.observation : null;
            available &= current.available;
            if (result == null) {
                result = new ConnectionMetricsInfo(0, 0, current.connectTime, 0, 0, 0, 0);
                result.earliestLastCommTime = current.getEarliestLastCommTime();
                result.readErrors = 0L;
                result.transportErrors = 0L;
                result.writeSuccesses = 0L;
                result.writeErrors = 0L;
                result.requestErrors = 0L;
                result.activeConnections = 0L;
                result.connectAttempts = 0L;
                result.connectFailures = 0L;
            }
            result.readBytes += current.readBytes;
            result.writeBytes += current.writeBytes;
            result.totalMessages += current.totalMessages;
            result.pendingMessages += current.pendingMessages;
            result.droppedMessages += current.droppedMessages;
            result.connectTime = Math.min(result.connectTime, current.connectTime);
            result.latestConnectTime = Math.max(result.getLatestConnectTime(), current.getLatestConnectTime());
            result.lastCommTime = Math.max(result.lastCommTime, current.lastCommTime);
            result.earliestLastCommTime = Math.min(result.getEarliestLastCommTime(), current.getEarliestLastCommTime());
            result.readErrors = sum(result.readErrors, current.readErrors);
            result.transportErrors = sum(result.transportErrors, current.transportErrors);
            result.writeSuccesses = sum(result.writeSuccesses, current.writeSuccesses);
            result.writeErrors = sum(result.writeErrors, current.writeErrors);
            result.requestErrors = sum(result.requestErrors, current.requestErrors);
            result.activeConnections = sum(result.activeConnections, current.activeConnections);
            result.connectAttempts = sum(result.connectAttempts, current.connectAttempts);
            result.connectFailures = sum(result.connectFailures, current.connectFailures);

            if (current.ackCount == null) {
                continue;
            }
            if (result.ackCount == null) {
                result.ackCount = 0L;
                result.ackTimeouts = 0L;
            }
            result.ackCount += current.ackCount;
            result.ackTimeouts = sum(result.ackTimeouts, current.ackTimeouts);
            if (current.ackCount == 0) {
                continue;
            }
            result.ackTotalDuration = sampled ? sum(result.ackTotalDuration, current.ackTotalDuration) : current.ackTotalDuration;
            result.ackMaxDuration = sampled ? max(result.ackMaxDuration, current.ackMaxDuration) : current.ackMaxDuration;
            // 快照没有最近确认的时间戳，不能用最大耗时冒充全局最近一次。
            result.ackLastDuration = sampled ? null : current.ackLastDuration;
            // 不将不同连接的分布起点合成一个并不存在的共同采样窗口。
            if (!sampled) {
                result.ackDurationObservationStart = current.ackDurationObservationStart;
            } else if (!Objects.equals(result.ackDurationObservationStart, current.ackDurationObservationStart)) {
                result.ackDurationObservationStart = null;
            }
            sampled = true;
            if (!completeDistribution) {
                continue;
            }
            long[] buckets = current.ackDurationBuckets;
            if (buckets == null || buckets.length != ConnectionMetricsSupport.ACK_DURATION_BUCKET_COUNT) {
                completeDistribution = false;
                result.ackDurationBuckets = null;
                continue;
            }
            if (result.ackDurationBuckets == null) {
                result.ackDurationBuckets = new long[ConnectionMetricsSupport.ACK_DURATION_BUCKET_COUNT];
            }
            for (int i = 0; i < buckets.length; i++) {
                if (buckets[i] < 0 || Long.MAX_VALUE - result.ackDurationBuckets[i] < buckets[i]) {
                    completeDistribution = false;
                    result.ackDurationBuckets = null;
                    break;
                }
                result.ackDurationBuckets[i] += buckets[i];
            }
        }
        if (result != null && result.ackDurationBuckets == null) {
            result.ackDurationObservationStart = null;
        }
        if (result != null) {
            if (!available && snapshotCount > 1) return null;
            result.available = available;
            result.observation = singleObservation;
        }
        return result;
    }

    private static Long sum(Long left, Long right) {
        return left == null || right == null ? null : left + right;
    }

    private static Double sum(Double left, Double right) {
        return left == null || right == null ? null : left + right;
    }

    private static Double max(Double left, Double right) {
        return left == null || right == null ? null : Math.max(left, right);
    }

    /** 保留新增观测字段前的完整构造器，兼容已编译的调用方。 */
    public ConnectionMetricsInfo(long readBytes, long writeBytes, long connectTime, long lastCommTime,
                                 Long latestConnectTime, Long earliestLastCommTime, long totalMessages, long pendingMessages,
                                 long droppedMessages, Long readErrors, Long transportErrors, Long writeSuccesses,
                                 Long writeErrors, Long requestErrors, Long ackCount, Long ackTimeouts,
                                 Double ackTotalDuration, Double ackAverageDuration, Double ackDurationP95, Double ackMaxDuration,
                                 Double ackLastDuration, Long ackDurationObservationStart, long[] ackDurationBuckets,
                                 Long activeConnections, Long connectAttempts, Long connectFailures) {
        this(readBytes, writeBytes, connectTime, lastCommTime, latestConnectTime, earliestLastCommTime,
             totalMessages, pendingMessages, droppedMessages, readErrors, transportErrors, writeSuccesses,
             writeErrors, requestErrors, ackCount, ackTimeouts, ackTotalDuration, ackAverageDuration,
             ackDurationP95, ackMaxDuration, ackLastDuration, ackDurationObservationStart, ackDurationBuckets,
             activeConnections, connectAttempts, connectFailures, true, null);
    }

    /** 保留新增物理连接字段前的完整构造器，兼容已编译的调用方。 */
    public ConnectionMetricsInfo(long readBytes, long writeBytes, long connectTime, long lastCommTime,
                                 Long latestConnectTime, Long earliestLastCommTime, long totalMessages, long pendingMessages,
                                 long droppedMessages, Long readErrors, Long transportErrors, Long writeSuccesses,
                                 Long writeErrors, Long requestErrors, Long ackCount, Long ackTimeouts,
                                 Double ackTotalDuration, Double ackAverageDuration, Double ackDurationP95, Double ackMaxDuration,
                                 Double ackLastDuration, Long ackDurationObservationStart, long[] ackDurationBuckets) {
        this(readBytes, writeBytes, connectTime, lastCommTime, latestConnectTime, earliestLastCommTime,
             totalMessages, pendingMessages, droppedMessages, readErrors, transportErrors, writeSuccesses,
             writeErrors, requestErrors, ackCount, ackTimeouts, ackTotalDuration, ackAverageDuration,
             ackDurationP95, ackMaxDuration, ackLastDuration, ackDurationObservationStart, ackDurationBuckets, null, null, null);
    }

    /** Keep the published seven-field constructor for existing protocol integrations. */
    public ConnectionMetricsInfo(long readBytes, long writeBytes, long connectTime, long lastCommTime,
                                 long totalMessages, long pendingMessages, long droppedMessages) {
        this.readBytes = readBytes;
        this.writeBytes = writeBytes;
        this.connectTime = connectTime;
        this.lastCommTime = lastCommTime;
        this.totalMessages = totalMessages;
        this.pendingMessages = pendingMessages;
        this.droppedMessages = droppedMessages;
    }

    /**
     * 保留新增时间边界字段前的完整构造器，兼容已编译的协议集成。
     */
    public ConnectionMetricsInfo(long readBytes, long writeBytes, long connectTime, long lastCommTime,
                                 long totalMessages, long pendingMessages, long droppedMessages,
                                 Long readErrors, Long transportErrors, Long writeSuccesses, Long writeErrors,
                                 Long ackCount, Long ackTimeouts, Double ackTotalDuration, Double ackAverageDuration,
                                 Double ackDurationP95, Double ackMaxDuration, Double ackLastDuration,
                                 Long ackDurationObservationStart, long[] ackDurationBuckets) {
        this(readBytes, writeBytes, connectTime, lastCommTime, totalMessages, pendingMessages, droppedMessages);
        this.readErrors = readErrors;
        this.transportErrors = transportErrors;
        this.writeSuccesses = writeSuccesses;
        this.writeErrors = writeErrors;
        this.ackCount = ackCount;
        this.ackTimeouts = ackTimeouts;
        this.ackTotalDuration = ackTotalDuration;
        this.ackAverageDuration = ackAverageDuration;
        this.ackDurationP95 = ackDurationP95;
        this.ackMaxDuration = ackMaxDuration;
        this.ackLastDuration = ackLastDuration;
        this.ackDurationObservationStart = ackDurationObservationStart;
        this.ackDurationBuckets = ackDurationBuckets;
    }

}
