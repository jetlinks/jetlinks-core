package org.jetlinks.core.metadata;

/**
 * 事实的半开有效区间 [from, to)，路径相对字段所在记录；整体记录声明则相对记录根。
 * 不表示采样/保存时间、计划或实际执行时间；这些事实应分别声明。
 * 来源负责提供 Unix 毫秒的 long/date 字段，包含结束日期等口径由来源先规范化。
 *
 * @param from 必需的有效起点路径
 * @param to 有效终点路径；仅 openEnd=true 时允许省略或读取为 null
 * @param openEnd 来源明确允许无截止日期；未声明时不能把缺失终点解释为永久有效
 * @since 1.3.3
 * @see SemanticRecord#validity(SemanticRecord.FieldValue)
 */
public record ValidityMapping(String from, String to, boolean openEnd) {
}
