package org.jetlinks.core.monitor.metrics;

import reactor.core.Disposable;

import java.util.Collection;
import java.util.ArrayDeque;
import java.util.IdentityHashMap;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 由运行实例直接持有的只读观测引用，绑定 target、共享 MetricSet 和少量插件局部视图。
 * 查询方通过已有业务索引取得实例后采样，不另建对象注册表、数值仓库或历史缓存。
 * 引用随 owner 一起回收；调用方不得长期缓存引用，采样期间允许 owner 关闭。
 *
 * @param <T> 公开的观测契约
 * @since 1.3.3
 */
public final class ObjectMetrics<T> implements Metrics, Disposable {
    private static final String epoch = UUID.randomUUID().toString();
    private static final AtomicLong sequence = new AtomicLong();

    private final MetricSet definition;
    private final T target;
    private final long instanceId = sequence.incrementAndGet();
    // 仅插件注册时分配局部视图；采样只读取不可变 Map，不加锁、不维护全局索引。
    private volatile Map<String, Observation> observations = Map.of();
    private boolean disposed;

    public ObjectMetrics(Class<T> contract, T target) {
        this.target = contract.cast(Objects.requireNonNull(target));
        this.definition = MetricSet.of(contract);
    }

    /** @return core 按契约共享的只读定义，不包含 target 或采样值 */
    public MetricSet getDefinition() {
        return definition;
    }

    @Override
    public synchronized <V> MetricRegistration observe(String scope, Class<V> contract, V observed) {
        Objects.requireNonNull(scope, "scope");
        if (disposed) return MetricRegistration.unsupported();
        return observe(scope, new ObjectMetrics<>(contract, observed));
    }

    /**
     * 挂载已有 owner 的局部观测引用，不复制数值或创建第二份实例身份。
     * 句柄只解除本次挂载，不关闭 observed；原 owner 负责其生命周期。
     */
    public synchronized MetricRegistration observe(String scope, ObjectMetrics<?> observed) {
        Objects.requireNonNull(scope, "scope");
        if (disposed) return MetricRegistration.unsupported();
        ObjectMetrics<?> view = Objects.requireNonNull(observed, "observed");
        var pending = new ArrayDeque<ObjectMetrics<?>>();
        var visited = new IdentityHashMap<ObjectMetrics<?>, Boolean>();
        pending.add(view);
        while (!pending.isEmpty()) {
            ObjectMetrics<?> next = pending.removeFirst();
            if (next == this) throw new IllegalArgumentException("cyclic observation");
            if (visited.put(next, Boolean.TRUE) == null)
                next.observations.values().forEach(child -> pending.addLast(child.view()));
        }
        Observation binding = new Observation(view);
        Map<String, Observation> updated = new LinkedHashMap<>(observations);
        updated.put(scope, binding);
        observations = Collections.unmodifiableMap(updated);
        return new Registration(this, scope, binding);
    }

    @Override public synchronized boolean isDisposed() { return disposed; }

    @Override
    public synchronized void dispose() {
        disposed = true;
        observations = Map.of();
    }

    // 此接收端只提供拉取式对象观测；原推送式计数 API 保持 noop 语义。
    @Override public void count(String operation, int inc) { }
    @Override public void value(String operation, double value) { }
    @Override public void error(String operation, Throwable error) { }

    private record Observation(ObjectMetrics<?> view) { }

    private static final class Registration implements MetricRegistration {
        private ObjectMetrics<?> owner;
        private Observation binding;
        private final String scope;

        Registration(ObjectMetrics<?> owner, String scope, Observation binding) {
            this.owner = owner;
            this.scope = scope;
            this.binding = binding;
        }

        @Override public boolean isSupported() { return true; }
        @Override public synchronized boolean isDisposed() {
            return owner == null || owner.isDisposed() || owner.observations.get(scope) != binding;
        }

        @Override
        public synchronized void dispose() {
            ObjectMetrics<?> current = owner;
            if (current == null) return;
            synchronized (current) {
                // 旧连接延迟关闭不能删除已替换的新视图；句柄同时释放插件类加载器引用。
                if (current.observations.get(scope) == binding) {
                    Map<String, Observation> updated = new LinkedHashMap<>(current.observations);
                    updated.remove(scope);
                    current.observations = updated.isEmpty() ? Map.of() : Collections.unmodifiableMap(updated);
                }
            }
            owner = null;
            binding = null;
        }
    }

    /** @return 当前值的临时快照，scope 由调用方提供，不在观测引用内重复保存 */
    public MetricSnapshot sample(String scope) {
        return sample(scope, null);
    }

    /**
     * 只读取投影内的 getter；空投影不读取值，未知指标不出现在结果中。
     *
     * @param scope 业务 owner 内的对象身份
     * @param properties 指标 ID 投影，null 表示全部；调用期间不可修改
     * @return 带实例身份和采样时间的快照；零值/null 为 available，单项读取异常为 unavailable
     */
    public MetricSnapshot sample(String scope, Collection<String> properties) {
        return sample(scope, properties, false);
    }

    /** 元数据仅在显式请求时生成；插件视图各自保留实例身份，连接替换不串接速率基线。 */
    public MetricSnapshot sample(String scope, Collection<String> properties, boolean includeMetadata) {
        long sampledAt = System.currentTimeMillis();
        Map<String, MetricSnapshot.Value> values = definition.read(target, properties);
        // 启动身份按类加载器共享，实例只常驻一个 long；字符串仅在响应边界生成。
        Map<String, Observation> registered = observations;
        Map<String, MetricSnapshot> children = registered.isEmpty() ? Map.of() : new LinkedHashMap<>();
        for (Map.Entry<String, Observation> entry : registered.entrySet()) {
            // 投影使用 scope.metric；空投影仍保留身份／定义，但不执行插件 getter。
            Collection<String> selected = properties == null ? null : properties.stream()
                .filter(id -> id.startsWith(entry.getKey() + "."))
                .map(id -> id.substring(entry.getKey().length() + 1)).toList();
            children.put(entry.getKey(), entry.getValue().view().sample(entry.getKey(), selected, includeMetadata));
        }
        return new MetricSnapshot(scope, epoch + ":" + instanceId, sampledAt, values,
                                  children, includeMetadata ? definition.getMetadata().toJson() : null);
    }
}
