package org.jetlinks.core.server;

import org.jetlinks.core.message.codec.EncodedMessage;
import org.jetlinks.core.monitor.metrics.ObjectMetrics;
import reactor.core.Scannable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import javax.annotation.Nonnull;
import java.net.InetSocketAddress;
import java.util.Objects;

/**
 * 客户端连接
 *
 * @author zhouhao
 * @since 1.1.6
 */
public interface ClientConnection extends Scannable {

    /**
     * @return 客户端地址
     */
    InetSocketAddress address();

    /**
     * 发送消息给客户端
     *
     * @param message 消息
     * @return void
     */
    Mono<Void> sendMessage(EncodedMessage message);

    /**
     * 接收来自客户端消息
     *
     * @return 消息流
     */
    Flux<EncodedMessage> receiveMessage();

    /**
     * 断开连接
     */
    void disconnect();

    /**
     * 连接是否还存活
     */
    boolean isAlive();

    /**
     * 监听连接断开,当连接断开时,将执行回调{@link Runnable#run()}
     *
     * @param callback callback
     * @since 1.2.2
     */
    default void onDisconnect(Runnable callback) {

    }

    /**
     * @param key a {@link Attr} to resolve for the component.
     * @return value
     * @see Attr#BUFFERED
     * @since 1.3.2
     */
    @Override
    default Object scanUnsafe(@Nonnull Attr key) {
        return null;
    }

    /**
     * 获取连接监控指标
     */
    default ConnectionMetrics metrics() {
        return null;
    }

    /**
     * 连接实例的可选观测引用；仅在本节点短暂采样，跨节点传递 MetricSnapshot。
     * 子视图随其注册 owner 释放，不能把连接级累计解释为设备自身的错误数。
     * @since 1.3.3
     */
    default ObjectMetrics<?> observation() {
        return null;
    }

    /**
     * 获取连接ID
     * @return ID
     */
    default String id(){
        return Integer.toHexString(System.identityHashCode(this));
    }

}
