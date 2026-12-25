package org.jetlinks.core.cluster;

import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.Map;

/**
 * 集群缓存,通常用于集群见共享数据.
 *
 * @param <K> Key
 * @param <V> Value
 * @author zhouhao
 * @since 1.0
 */
public interface ClusterCache<K, V> {

    /** 全条件与存储端截止时间（Unix 毫秒，0 为无限制）在同一原子操作中核验。
     * 原子性限于实际执行的存储节点；跨节点复制和故障切换的持久性由存储部署保证。 */
    default Mono<Boolean> compareAndSet(Map<? extends K, ? extends V> expected,
                                        Map<? extends K, ? extends V> updates, long notBefore, long deadline) {
        return Mono.error(() -> new UnsupportedOperationException("guarded cache updates unavailable"));
    }

    /** 同时保证 compareAndSet 和带 expected 的 clearExcept 原子性。 */
    default boolean supportsAtomicUpdates() {
        return false;
    }

    /** 原子比较一个键并替换同一缓存的完整更新集合；null expected 表示尚不存在，null 更新值删除对应键。 */
    default Mono<Boolean> compareAndSet(K key, V expected, Map<? extends K, ? extends V> updates) {
        return Mono.error(new UnsupportedOperationException("atomic cache replacement unavailable"));
    }

    default Mono<Boolean> clearExcept(K key, V expected, Collection<K> retainedKeys) {
        return Mono.error(new UnsupportedOperationException("conditional cache cleanup unavailable"));
    }

    /**
     * 根据Key获取值,值不存在时返回{@link Mono#empty()}
     *
     * @param key Key
     * @return 值
     */
    Mono<V> get(K key);

    /**
     * 批量获取缓存
     *
     * @param key key集合
     * @return 键值对
     */
    Flux<Map.Entry<K, V>> get(Collection<K> key);

    /**
     * 设置值
     *
     * @param key   key
     * @param value value
     * @return 是否成功
     */
    Mono<Boolean> put(K key, V value);

    /**
     * 设置值,如果值以及存在则忽略.
     *
     * @param key   key
     * @param value value
     * @return 是否成功
     */
    Mono<Boolean> putIfAbsent(K key, V value);

    /**
     * 根据key删除缓存
     *
     * @param key key
     * @return 是否删除成功
     */
    Mono<Boolean> remove(K key);

    /**
     * 获取值然后删除
     *
     * @param key key
     * @return value
     */
    Mono<V> getAndRemove(K key);

    /**
     * 批量删除缓存
     *
     * @param key key
     * @return 是否删除成
     */
    Mono<Boolean> remove(Collection<K> key);

    /**
     * 判断缓存中是否包含key
     *
     * @param key key
     * @return 是否包含key
     */
    Mono<Boolean> containsKey(K key);

    /**
     * 获取缓存的所有key
     *
     * @return key流
     */
    Flux<K> keys();

    /**
     * 获取缓存的所有值
     *
     * @return value 流
     */
    Flux<V> values();

    /**
     * 批量设置值
     *
     * @param multi 批量缓存
     * @return 是否成功
     */
    Mono<Boolean> putAll(Map<? extends K, ? extends V> multi);

    /**
     * @return 缓存数量
     */
    Mono<Integer> size();

    /**
     * @return 所有键值对
     */
    Flux<Map.Entry<K, V>> entries();

    /**
     * 清空缓存
     *
     * @return 清空结果
     */
    Mono<Void> clear();

    /**
     * 刷新缓存信息
     *
     * @return void
     * @since 1.1.6
     */
    default Mono<Void> refresh(Collection<? extends K> keys) {
        return Mono.empty();
    }

    /**
     * 刷新全部缓存信息
     *
     * @return void
     * @since 1.1.6
     */
    default Mono<Void> refresh() {
        return Mono.empty();
    }
}
