package org.jetlinks.core.cache;

import org.jetlinks.core.config.ConfigKey;
import reactor.core.publisher.Sinks;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Map;
import java.util.Queue;

/**
 * 基于文件的本地队列,可使用此队列进行数据本地持久化
 *
 * @param <T> 队列元素类型
 * @see FileQueue.Builder
 * @since 1.1.7
 */
public interface FileQueue<T> extends Queue<T> {

    /**
     * 使用Builder创建FileQueue
     *
     * @param <T> 队列元素类型
     * @return Builder
     */
    static <T> Builder<T> builder() {
        return new SPIFileQueueBuilder<>();
    }

    /**
     * 关闭队列
     */
    void close();

    /**
     * 立即写出到文件
     */
    void flush();

    /**
     * 删除第一个元素并返回该元素
     *
     * @return 被删除的元素
     */
    T removeFirst();

    /**
     * 删除最后一个元素并返回该元素
     *
     * @return 被删除的元素
     */
    T removeLast();

    /**
     * FIFO: poll at most {@code size} items into {@code container}. Returns how many were added.
     * Caller owns/reuses {@code container}. {@code size <= 0} → 0.
     */
    default int poll(int size, Collection<? super T> container) {
        if (size <= 0) {
            return 0;
        }
        int n = 0;
        while (n < size) {
            T t = poll();
            if (t == null) {
                break;
            }
            container.add(t);
            n++;
        }
        return n;
    }

    /**
     * LIFO equivalent using {@link #removeLast()}.
     * Caller owns/reuses {@code container}. {@code size <= 0} → 0.
     */
    default int pollLast(int size, Collection<? super T> container) {
        if (size <= 0) {
            return 0;
        }
        int n = 0;
        while (n < size) {
            T t = removeLast();
            if (t == null) {
                break;
            }
            container.add(t);
            n++;
        }
        return n;
    }

    /**
     * 队列构造器
     *
     * @param <T>
     */
    interface Builder<T> {

        /**
         * 队列名称,不能为空
         *
         * @param name 名称
         * @return this
         */
        Builder<T> name(String name);

        /**
         * 指定数据文件存储路径
         *
         * @param path 存储路径
         * @return this
         */
        Builder<T> path(Path path);

        /**
         * 指定其他配置
         *
         * @param options 配置
         * @return this
         */
        Builder<T> options(Map<String, Object> options);

        /**
         * 指定其他配置
         *
         * @param key   Key
         * @param value Value
         * @return this
         */
        Builder<T> option(String key, Object value);

        /**
         * 指定其他配置
         *
         * @param key   Key
         * @param value Value
         * @return this
         */
        <V> Builder<T> option(ConfigKey<V> key, V value);

        /**
         * 构造队列
         *
         * @return 队列
         */
        FileQueue<T> build();

        /**
         * 构造一个Sinks.Many,可通过{@link Sinks.Many#tryEmitNext(Object)} 写入数据
         * 通过{@link reactor.core.publisher.Flux#subscribe()}订阅数据,仅支持一个订阅者.
         * {@link reactor.core.publisher.Flux} 可通过 {@link Sinks.Many#asFlux()} 获取
         *
         * 完成或失败时，等待下游按需取完已有记录再关闭。取消订阅时按配置清空或保留队列中剩余的记录。
         * 保留模式只保护尚未开始出队的记录。取消与 poll 并发时，Reactor 可能丢弃正在交付的记录，
         * 下游可能收不到该记录，队列不会自动重新入队。关闭时的非致命异常记入日志，不覆盖流的终止信号。
         *
         * @param clearWhenDispose 取消订阅时是否清空剩余记录
         * @return FluxProcessor
         * @see Sinks.Many#tryEmitNext(Object)
         * @see reactor.core.publisher.Flux#subscribe()
         */
        default Sinks.Many<T> buildFluxProcessor(boolean clearWhenDispose) {
            return new UnicastFileQueue<>(build(), clearWhenDispose).sink;
        }
    }
}
