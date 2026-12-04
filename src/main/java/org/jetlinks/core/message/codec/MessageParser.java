package org.jetlinks.core.message.codec;

import org.jetlinks.core.message.codec.parser.MessageParserBuilder;
import org.jetlinks.core.monitor.metrics.ObjectMetrics;
import org.jetlinks.core.monitor.metrics.ObjectMetricsSource;
import reactor.core.Disposable;

import java.util.List;

/**
 * 自定义报文解析规则. 用于协议包自定义TCP粘拆包规则等场景.
 *
 * @author zhouhao
 * @since 1.3.2
 */
public interface MessageParser extends Disposable, ObjectMetricsSource {

    /**
     * 处理报文.返回处理后的结果.
     *
     * @param message 报文
     * @return 报文列表
     */
    List<? extends EncodedMessage> handle(EncodedMessage message);

    /**
     * 本次读取使用的只读观测引用，可按需创建，调用方不得长期缓存或跨节点传递。
     * null 表示旧实现或未提供此能力，不表示已采样的零值。
     * @since 1.3.3
     */
    @Override
    default ObjectMetrics<?> observation() {
        return null;
    }

    /**
     * 断开链接时被调用,释放资源.
     */
    @Override
    void dispose();

    static MessageParserBuilder builder() {
        return MessageParserBuilder.builder();
    }
}
