package org.jetlinks.core.cache;

import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Per-key reactive cache that owns stored values. A loader retains ownership of its intermediate
 * resources and hands off only its emitted result, as defined by {@link #compute}.
 */
public interface ReactiveCacheContainer<K, V> extends Disposable {

    /**
     * Apply one lazy, shared update, serialized with this key's other accepted updates.
     * An updater error or empty result preserves an existing value; remove/take explicitly evicts it.
     * Ownership transfers only for emitted result values. The loader remains responsible for its
     * intermediate resources and signals discarded before emission, including a cancelled MonoSink.
     */
    Mono<V> compute(K key, BiFunction<K, V, Mono<V>> compute);

    /** Load once when absent, with the same result ownership boundary as {@link #compute}. */
    Mono<V> computeIfAbsent(K key, Function<K, Mono<V>> compute);

    Mono<V> get(K key, Mono<V> defaultValue);

    V put(K key, V value);

    boolean containsKey(K key);

    V getNow(K key);

    V remove(K key);

    /**
     * Remove an entry and transfer ownership of its loaded value to the caller without disposing it.
     * Pending loads are cancelled; late results delivered to the cache are released and cannot
     * repopulate the entry. The loader owns signals it discards before delivering them to the cache.
     */
    default V take(K key) {
        throw new UnsupportedOperationException("Cache ownership transfer is not supported");
    }

    Flux<V> values();

    List<V> valuesNow();

    void clear();

    static <K, T> ReactiveCacheContainer<K, T> create() {
        return new DefaultReactiveCacheContainer<>();
    }
}
