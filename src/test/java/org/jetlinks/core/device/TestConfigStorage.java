package org.jetlinks.core.device;

import org.jetlinks.core.Value;
import org.jetlinks.core.Values;
import org.jetlinks.core.config.ConfigStorage;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.function.Tuple2;
import reactor.util.function.Tuples;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;

public class TestConfigStorage implements ConfigStorage {

    private final ConcurrentMap<String, Object> storage = new ConcurrentHashMap<>();

    @Override
    public Mono<Boolean> compareAndSet(Map<String, Object> expected, Map<String, Object> updates, long notBefore, long deadline) {
        return Mono.fromSupplier(() -> {
            synchronized (storage) {
                long now = System.currentTimeMillis();
                if (now < notBefore || deadline > 0 && now >= deadline) return false;
                if (expected.entrySet().stream().anyMatch(e -> !java.util.Objects.equals(storage.get(e.getKey()), e.getValue()))) return false;
                updates.forEach((key, value) -> { if (value == null) storage.remove(key); else storage.put(key, value); });
                return true;
            }
        });
    }

    @Override
    public boolean supportsAtomicUpdates() {
        return true;
    }

    @Override
    public Mono<Boolean> clearExcept(String key, Object expected, Collection<String> retainedKeys) {
        return Mono.fromSupplier(() -> {
            synchronized (storage) {
                if (!java.util.Objects.equals(storage.get(key), expected)) return false;
                storage.keySet().removeIf(name -> !retainedKeys.contains(name));
                return true;
            }
        });
    }

    @Override
    public Mono<Boolean> compareAndSet(String key, Object expected, Map<String, Object> updates) {
        return Mono.fromSupplier(() -> {
            synchronized (storage) {
                if (!java.util.Objects.equals(storage.get(key), expected)) return false;
                updates.forEach((name, value) -> { if (value == null) storage.remove(name); else storage.put(name, value); });
                return true;
            }
        });
    }

    @Override
    public Mono<Value> getConfig(String key) {
        return Mono.justOrEmpty(Optional.of(key).map(storage::get))
                .map(Value::simple)
                .cache();
    }


    @Override
    public Mono<Values> getConfigs(Collection<String> key) {
        return Flux.fromIterable(key)
                .filter(storage::containsKey)
                .map((k) -> Tuples.of(k, storage.get(k)))
                .collect(Collectors.toMap(Tuple2::getT1, Tuple2::getT2))
                .map(Values::of)
                ;
    }

    @Override
    public Mono<Boolean> setConfigs(Map<String, Object> values) {
        return Mono.fromRunnable(() -> storage.putAll(values)).thenReturn(true);
    }

    @Override
    public Mono<Boolean> setConfig(String key, Object value) {
        return Mono.fromRunnable(() -> storage.put(key, value)).thenReturn(true);
    }

    @Override
    public Mono<Boolean> remove(String key) {
        return Mono.justOrEmpty(key)
                .map(storage::remove)
                .then().thenReturn(true);
    }

    @Override
    public Mono<Value> getAndRemove(String key) {
        return getConfig(key)
                .flatMap(v->remove(key).thenReturn(v));
    }

    @Override
    public Mono<Boolean> remove(Collection<String> key) {
        return Flux.fromIterable(key)
                .doOnNext(storage::remove)
                .then().thenReturn(true);
    }

    @Override
    public Mono<Boolean> clear() {
        return Mono.fromRunnable(storage::clear);
    }
}
