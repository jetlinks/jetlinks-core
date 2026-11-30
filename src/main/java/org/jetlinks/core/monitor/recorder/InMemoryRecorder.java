package org.jetlinks.core.monitor.recorder;

import org.jetlinks.core.Key;
import reactor.core.Exceptions;
import reactor.util.context.ContextView;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.concurrent.atomic.AtomicReferenceFieldUpdater;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 一次执行内的选择性记录器，只保留白名单元数据和局部操作关系。
 *
 * <p>工厂复用字段索引，实例不跨订阅共享。操作以局部序号关联，不分配完整 ActionRecord、
 * UUID、链路上下文或堆栈；业务结果只能经显式 tag/attribute 摘要进入记录。
 * 元数据沿用 RecordMetadata 的约定：调用方提供已裁剪的不可变摘要，
 * 本类只冻结记录结构，不递归复制、校验或序列化值，不提供字节容量保证。</p>
 *
 * <p>所有写入和释放使用 CAS；快照中每个操作自身一致，跨操作一致性由调用方的执行屏障保证。
 * 本类不订阅业务、不执行 I/O、不管理历史留存或全局缓存。</p>
 *
 * @since 1.3.3
 * @see Recorder#combine(Recorder...)
 * @see org.jetlinks.core.monitor.observation.Observations
 * @see org.jetlinks.core.monitor.observation.RecordMetadata
 */
public final class InMemoryRecorder implements Recorder, AutoCloseable {

    private static final int TRUNCATED = 1;
    private static final int CLOSED = 2;
    // Updater 和数组访问器只创建一次，执行实例内只保留字段与原生数组。
    private static final AtomicIntegerFieldUpdater<InMemoryRecorder> SIZE =
        AtomicIntegerFieldUpdater.newUpdater(InMemoryRecorder.class, "size");
    private static final AtomicIntegerFieldUpdater<InMemoryRecorder> FLAGS =
        AtomicIntegerFieldUpdater.newUpdater(InMemoryRecorder.class, "flags");
    private static final VarHandle ACTIONS = MethodHandles.arrayElementVarHandle(MemoryAction[].class);

    private final Selection selection;
    private final MemoryAction<?>[] actions;
    private final long originNanos = System.nanoTime();
    private volatile int size;
    private volatile int flags;

    private InMemoryRecorder(Selection selection) {
        this.selection = selection;
        actions = new MemoryAction<?>[selection.maxActions];
    }

    /** 创建可跨执行复用的字段选择工厂；每次 get 返回独立接收端。 */
    public static Supplier<InMemoryRecorder> factory(Set<String> tags, Set<String> attributes) {
        return factory(tags, attributes, 32);
    }

    /**
     * 预编译字段白名单和操作数上限，值由调用方保证已裁剪且不可变。
     * 类型化 Key 的合并函数必须无副作用，CAS 竞争时可能重试。
     *
     * @param tags 保留的 tag 名称
     * @param attributes 保留的 attribute 名称
     * @param maxActions 单次执行允许的操作数，必须为正数
     * @return 创建独立接收端的无状态工厂
     */
    public static Supplier<InMemoryRecorder> factory(Set<String> tags, Set<String> attributes, int maxActions) {
        if (maxActions <= 0) throw new IllegalArgumentException("maxActions must be positive");
        Map<String, Integer> tagIndexes = indexes(tags, 0);
        Map<String, Integer> attributeIndexes = indexes(attributes, tagIndexes.size());
        Selection selection = new Selection(tagIndexes, attributeIndexes, maxActions);
        return () -> new InMemoryRecorder(selection);
    }

    private static Map<String, Integer> indexes(Set<String> names, int offset) {
        Map<String, Integer> result = new LinkedHashMap<>();
        for (String name : Set.copyOf(names)) {
            result.put(name, offset + result.size());
        }
        return Collections.unmodifiableMap(result);
    }

    @Override
    public <E> ActionRecorder<E> action(CharSequence action) {
        return create(action, -1);
    }

    private <E> ActionRecorder<E> create(CharSequence name, int parentId) {
        if (closed()) return ActionRecorder.noop();
        int index;
        do {
            index = size;
            if (index >= actions.length) {
                truncate();
                return ActionRecorder.noop();
            }
        } while (!SIZE.compareAndSet(this, index, index + 1));
        MemoryAction<E> action = new MemoryAction<>(index, parentId, name.toString());
        ACTIONS.setVolatile(actions, index, action);
        // close 可与已预留但尚未发布的操作并发；迟到发布者负责释放自己的状态。
        if (closed()) {
            action.frame = Frame.DISCARDED;
            ACTIONS.compareAndSet(actions, index, action, null);
            return ActionRecorder.noop();
        }
        return action;
    }

    /**
     * 返回记录结构不可变的当前快照，不终止操作；元数据保留调用方提供的不可变引用。
     * 局部 id 仅在本接收端内唯一，根 parentId 为-1。
     * 应在相关步骤完成后提取；仍在执行的操作会明确标记为 created/running。
     */
    public Snapshot snapshot() {
        List<ActionSnapshot> result = new ArrayList<>();
        long now = System.nanoTime();
        for (int i = 0, count = size; i < count; i++) {
            MemoryAction<?> action = (MemoryAction<?>) ACTIONS.getVolatile(actions, i);
            if (action == null) continue;
            Frame frame = action.frame;
            if (frame == Frame.DISCARDED) continue;
            result.add(new ActionSnapshot(action.id, action.parentId, action.name, frame.status,
                frame.timestamp, frame.status == Status.running ? Math.max(0, now - frame.startNanos) : frame.useNanos,
                fields(selection.tags, frame.values), fields(selection.attributes, frame.values),
                frame.errorType, frame.errorMessage, frame.timestamp == 0 ? null : frame.startNanos - originNanos));
        }
        return new Snapshot(result, (flags & TRUNCATED) != 0);
    }

    private static Map<String, Object> fields(Map<String, Integer> indexes, Object[] values) {
        if (values == null || indexes.isEmpty()) return Map.of();
        String firstName = null;
        Object firstValue = null;
        Map<String, Object> result = null;
        for (Map.Entry<String, Integer> entry : indexes.entrySet()) {
            Object value = values[entry.getValue()];
            if (value == null) continue;
            if (firstName == null) {
                firstName = entry.getKey();
                firstValue = value;
            } else {
                if (result == null) {
                    result = new LinkedHashMap<>();
                    result.put(firstName, firstValue);
                }
                result.put(entry.getKey(), value);
            }
        }
        // 多数步骤只输出一个摘要，避免为零/单字段分配哈希表和包装器。
        if (result != null) return Collections.unmodifiableMap(result);
        return firstName == null ? Map.of() : Map.of(firstName, firstValue);
    }

    /** 释放已保留的值并禁止后续写入；已提取的快照继续有效，不重置或复用本实例。 */
    @Override
    public void close() {
        if ((FLAGS.getAndUpdate(this, value -> value | CLOSED) & CLOSED) != 0) return;
        // 只清理已预留槽位；关闭后才预留或发布的操作由 create 的关闭检查自行释放。
        for (int i = 0, count = size; i < count; i++) {
            MemoryAction<?> action = (MemoryAction<?>) ACTIONS.getAndSet(actions, i, null);
            if (action != null) action.frame = Frame.DISCARDED;
        }
    }

    private boolean closed() { return (flags & CLOSED) != 0; }
    private void truncate() {
        if ((flags & TRUNCATED) == 0) FLAGS.getAndUpdate(this, value -> value | TRUNCATED);
    }

    /** 操作生命周期；completed 只表示执行完成，不代表业务已持久化。 */
    public enum Status { created, running, completed, failed, cancelled }

    /** 执行快照；truncated 表示操作数超限或元数据/错误摘要提取不完整。 */
    public record Snapshot(List<ActionSnapshot> actions, boolean truncated) {
        public Snapshot { actions = List.copyOf(actions); }
    }

    /**
     * 不持有原操作、上下文或 Throwable；元数据沿用来源的不可变摘要引用。
     * startOffsetNanos 是相对本次记录创建时刻的单调时钟偏移，未启动或旧快照为 null。
     * 不同记录器的偏移不可直接比较。
     */
    public record ActionSnapshot(int id, int parentId, String action, Status status, long timestamp,
                                 long useNanos, Map<String, Object> tags, Map<String, Object> attributes,
                                 String errorType, String errorMessage, Long startOffsetNanos) {
        public ActionSnapshot(int id, int parentId, String action, Status status, long timestamp,
                              long useNanos, Map<String, Object> tags, Map<String, Object> attributes,
                              String errorType, String errorMessage) {
            this(id, parentId, action, status, timestamp, useNanos, tags, attributes, errorType, errorMessage, null);
        }
    }

    private record Selection(Map<String, Integer> tags, Map<String, Integer> attributes, int maxActions) {
        int fields() { return tags.size() + attributes.size(); }
    }

    private record Frame(Object[] values, Status status, long timestamp, long startNanos,
                         long useNanos, String errorType, String errorMessage) {
        static final Frame CREATED = new Frame(null, Status.created, 0, 0, 0, null, null);
        static final Frame DISCARDED = new Frame(null, Status.completed, 0, 0, 0, null, null);
        boolean ended() { return status.ordinal() >= Status.completed.ordinal(); }
    }

    private final class MemoryAction<E> implements ActionRecorder<E> {
        @SuppressWarnings("rawtypes")
        private static final AtomicReferenceFieldUpdater<MemoryAction, Frame> FRAME =
            AtomicReferenceFieldUpdater.newUpdater(MemoryAction.class, Frame.class, "frame");

        private final int id;
        private final int parentId;
        private final String name;
        private volatile Frame frame = Frame.CREATED;

        private MemoryAction(int id, int parentId, String name) {
            this.id = id;
            this.parentId = parentId;
            this.name = name;
        }

        private boolean writable() { return !closed() && !frame.ended(); }

        private <V> ActionRecorder<E> write(Map<String, Integer> indexes, String name, Key<V> key, V value) {
            Integer index = indexes.get(name);
            if (index == null || value == null || !writable()) return this;
            try {
                Frame previous;
                do {
                    previous = frame;
                    if (closed() || previous.ended()) return this;
                    Object selected = value;
                    Object old = previous.values == null ? null : previous.values[index];
                    if (old != null && key != null) selected = merge(key, old, value);
                    // 合并之后才判断引用未变，既跳过重复快照复制，也保留 Key 的累计语义。
                    if (old == selected) return this;
                    Object[] fields = previous.values == null ? new Object[selection.fields()] : previous.values.clone();
                    fields[index] = selected;
                    Frame next = new Frame(fields, previous.status, previous.timestamp, previous.startNanos,
                        previous.useNanos, previous.errorType, previous.errorMessage);
                    if (FRAME.compareAndSet(this, previous, next)) return this;
                } while (true);
            } catch (Throwable error) {
                Exceptions.throwIfFatal(error);
                truncate();
                return this;
            }
        }

        @SuppressWarnings("unchecked")
        private <V> Object merge(Key<V> key, Object old, V value) { return key.apply((V) old, value); }

        @Override
        public ActionRecorder<E> tag(String key, Object value) { return write(selection.tags, key, null, value); }
        @Override
        public <V> ActionRecorder<E> tag(Key<V> key, V value) { return write(selection.tags, key.getKey(), key, value); }
        @Override
        public <V> ActionRecorder<E> attribute(Key<V> key, V value) { return write(selection.attributes, key.getKey(), key, value); }
        @Override
        public ActionRecorder<E> attribute(String key, Object value) { return write(selection.attributes, key, null, value); }
        @Override
        public <V> ActionRecorder<E> tag(Key<V> key, Supplier<V> value) { return supplied(selection.tags, key, value); }
        @Override
        public <V> ActionRecorder<E> attribute(Key<V> key, Supplier<V> value) { return supplied(selection.attributes, key, value); }

        private <V> ActionRecorder<E> supplied(Map<String, Integer> indexes, Key<V> key, Supplier<V> supplier) {
            if (!indexes.containsKey(key.getKey()) || !writable()) return this;
            try { return write(indexes, key.getKey(), key, supplier.get()); }
            catch (Throwable error) { Exceptions.throwIfFatal(error); truncate(); return this; }
        }

        @Override
        public ActionRecorder<E> tags(Map<String, Object> values) { return bulk(selection.tags, values); }
        @Override
        public ActionRecorder<E> attributes(Map<String, Object> values) { return bulk(selection.attributes, values); }

        private ActionRecorder<E> bulk(Map<String, Integer> indexes, Map<String, Object> values) {
            if (values == null || !writable()) return this;
            while (true) {
                Frame previous = frame;
                if (closed() || previous.ended()) return this;
                Object[] fields = null;
                // 只读取白名单；同一批字段共用一次复制与提交，快照不会看到半批更新。
                for (Map.Entry<String, Integer> entry : indexes.entrySet()) {
                    Object value;
                    try {
                        value = values.get(entry.getKey());
                    } catch (Throwable error) {
                        Exceptions.throwIfFatal(error);
                        truncate();
                        continue;
                    }
                    if (value == null) continue;
                    int index = entry.getValue();
                    if (previous.values != null && previous.values[index] == value) continue;
                    if (fields == null) {
                        fields = previous.values == null ? new Object[selection.fields()] : previous.values.clone();
                    }
                    fields[index] = value;
                }
                if (fields == null) return this;
                Frame next = new Frame(fields, previous.status, previous.timestamp, previous.startNanos,
                    previous.useNanos, previous.errorType, previous.errorMessage);
                // 单字段写入或生命周期变化可能抢先提交，重试时必须基于最新 Frame 合并。
                if (FRAME.compareAndSet(this, previous, next)) return this;
            }
        }

        @Override
        public ActionRecorder<E> start(ContextView context) {
            Frame previous;
            do {
                previous = frame;
                if (closed() || previous.status != Status.created) return this;
            } while (!FRAME.compareAndSet(this, previous, new Frame(previous.values, Status.running,
                System.currentTimeMillis(), System.nanoTime(), 0, null, null)));
            return this;
        }

        @Override
        public ActionRecorder<E> complete() { return finish(Status.completed, null); }
        @Override
        public ActionRecorder<E> cancel() { return finish(Status.cancelled, null); }
        @Override
        public ActionRecorder<E> error(Throwable error) { return finish(Status.failed, Objects.requireNonNull(error, "error")); }

        private ActionRecorder<E> finish(Status status, Throwable error) {
            if (!writable()) return this;
            String message = null;
            if (error != null) {
                try {
                    message = error.getMessage();
                    if (message != null && message.length() > 512) { message = message.substring(0, 512); truncate(); }
                } catch (Throwable failure) { Exceptions.throwIfFatal(failure); truncate(); }
            }
            Frame previous;
            do {
                previous = frame;
                if (closed() || previous.ended()) return this;
            } while (!FRAME.compareAndSet(this, previous, new Frame(previous.values, status, previous.timestamp,
                previous.startNanos, previous.status == Status.running ? System.nanoTime() - previous.startNanos : 0,
                error == null ? null : error.getClass().getName(), message)));
            return this;
        }

        @Override
        public <T> ActionRecorder<T> child(CharSequence action) { return create(action, id); }
        @Override
        public ActionRecorder<E> value(E value) { return this; }
        @Override
        public ActionRecorder<E> valueConverter(Function<E, Object> converter) { return this; }
    }

}
