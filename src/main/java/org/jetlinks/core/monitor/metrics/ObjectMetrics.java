package org.jetlinks.core.monitor.metrics;

import reactor.core.Disposable;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 运行实例的只读观测引用，绑定 target、共享 MetricSet 和少量插件局部视图。
 * 查询方通过已有业务索引取得实例后采样，不另建对象注册表、数值仓库或历史缓存。
 * 可由owner共享或按需创建；调用方不得长期缓存引用，采样期间允许owner关闭。
 *
 * @param <T> 公开的观测契约
 * @since 1.3.3
 */
public final class ObjectMetrics<T> implements Metrics, Disposable, ObjectMetricsSource {
    private static final String epoch = UUID.randomUUID().toString();
    private static final AtomicLong sequence = new AtomicLong();

    private final MetricSet definition;
    private volatile T target;
    private final long instanceId;
    // 仅插件注册时分配局部视图；采样只读取不可变 Map，不加锁、不维护全局索引。
    private volatile Map<String, Registration> observations = Map.of();
    private boolean disposed;

    public ObjectMetrics(Class<T> contract, T target) {
        this(contract, target, newInstanceId());
    }

    /** 临时引用沿用owner预留的实例编号，不以每次查询创建的新引用作为计数基线。 */
    public ObjectMetrics(Class<T> contract, T target, long instanceId) {
        T observed = contract.cast(Objects.requireNonNull(target));
        this.instanceId = instanceId;
        this.definition = MetricSet.of(contract);
        // 空根仅承载子视图，持有运行对象不会提供额外读数。
        this.target = definition.getMetrics().isEmpty() ? null : observed;
    }

    /** @return owner生命周期内预留一次的稳定编号，只需保存一个long */
    public static long newInstanceId() { return sequence.incrementAndGet(); }

    /** 在响应边界生成包含本进程启动身份的编号，owner仅需常驻原始long。 */
    public static String instanceId(long instanceId) { return epoch + ":" + instanceId; }

    @Override
    public ObjectMetrics<?> observation() { return this; }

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
        return observeSource(scope, observed);
    }

    /** 只登记来源，采样时获取引用；不提前创建或常驻保存来源生成的临时视图。 */
    public synchronized MetricRegistration observeSource(String scope, ObjectMetricsSource observed) {
        Objects.requireNonNull(scope, "scope");
        if (disposed) return MetricRegistration.unsupported();
        ObjectMetricsSource source = Objects.requireNonNull(observed, "observed");
        var pending = new ArrayDeque<ObjectMetrics<?>>();
        var visited = new IdentityHashMap<ObjectMetrics<?>, Boolean>();
        if (source instanceof ObjectMetrics<?> view) pending.add(view);
        while (!pending.isEmpty()) {
            ObjectMetrics<?> next = pending.removeFirst();
            if (next == this) throw new IllegalArgumentException("cyclic observation");
            if (visited.put(next, Boolean.TRUE) == null) {
                for (Registration child : next.observations.values()) {
                    if (child.source instanceof ObjectMetrics<?> registered) pending.addLast(registered);
                }
            }
        }
        Registration binding = new Registration(this, scope, source);
        Map<String, Registration> updated = new LinkedHashMap<>(observations);
        Registration previous = updated.put(scope, binding);
        if (previous != null) previous.clear();
        observations = Map.copyOf(updated);
        return binding;
    }

    @Override public synchronized boolean isDisposed() { return disposed; }

    @Override
    public synchronized void dispose() {
        disposed = true;
        target = null;
        observations.values().forEach(Registration::clear);
        observations = Map.of();
    }

    // 此接收端只提供拉取式对象观测；原推送式计数 API 保持 noop 语义。
    @Override public void count(String operation, int inc) { }
    @Override public void value(String operation, double value) { }
    @Override public void error(String operation, Throwable error) { }

    private static final class Registration implements MetricRegistration {
        private volatile ObjectMetrics<?> owner;
        private volatile ObjectMetricsSource source;
        private String scope;

        Registration(ObjectMetrics<?> owner, String scope, ObjectMetricsSource source) {
            this.owner = owner;
            this.scope = scope;
            this.source = source;
        }

        @Override public boolean isSupported() { return true; }
        @Override public boolean isDisposed() { return owner == null; }

        @Override
        public void dispose() {
            ObjectMetrics<?> current = owner;
            if (current == null) return;
            synchronized (current) {
                if (owner != current) return;
                // 旧连接延迟关闭不能删除已替换的新视图；句柄同时释放插件类加载器引用。
                if (current.observations.get(scope) == this) {
                    Map<String, Registration> updated = new LinkedHashMap<>(current.observations);
                    updated.remove(scope);
                    current.observations = Map.copyOf(updated);
                }
                clear();
            }
        }

        /** 仅在owner锁内调用，不调用子owner或获取其他注册锁。 */
        private void clear() {
            source = null;
            scope = null;
            owner = null;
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
        var path = new IdentityHashMap<Object, Boolean>();
        path.put(this, Boolean.TRUE);
        return sample(scope, properties, includeMetadata, path);
    }

    private MetricSnapshot sample(String scope, Collection<String> properties, boolean includeMetadata,
                                  IdentityHashMap<Object, Boolean> path) {
        long sampledAt = System.currentTimeMillis();
        Map<String, MetricSnapshot.Value> values = definition.read(target, properties);
        // 启动身份按类加载器共享，实例只常驻一个 long；字符串仅在响应边界生成。
        Map<String, Registration> registered = observations;
        Map<String, MetricSnapshot> children = registered.isEmpty() ? Map.of() : new LinkedHashMap<>();
        for (Map.Entry<String, Registration> entry : registered.entrySet()) {
            ObjectMetricsSource source = entry.getValue().source;
            if (source == null || path.put(source, Boolean.TRUE) != null) continue;
            // 投影使用 scope.metric；空投影仍保留身份／定义，但不执行插件 getter。
            Collection<String> selected = properties == null ? null : properties.stream()
                .filter(id -> id.startsWith(entry.getKey() + "."))
                .map(id -> id.substring(entry.getKey().length() + 1)).toList();
            ObjectMetrics<?> child = null;
            boolean childAdded = false;
            try {
                child = source.observation();
                if (child == null || child != source && path.containsKey(child)) continue;
                if (child != source) {
                    path.put(child, Boolean.TRUE);
                    childAdded = true;
                }
                children.put(entry.getKey(), child.sample(entry.getKey(), selected, includeMetadata, path));
            } catch (Throwable error) {
                reactor.core.Exceptions.throwIfFatal(error);
                // 来源暂不可用时不伪造零值，也不保留异常或生成新常驻状态。
            } finally {
                if (childAdded) path.remove(child);
                path.remove(source);
            }
        }
        return new MetricSnapshot(scope, instanceId(instanceId), sampledAt, values,
                                  children, includeMetadata ? definition.getMetadata().toJson() : null);
    }
}
