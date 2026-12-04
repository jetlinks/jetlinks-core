package org.jetlinks.core.monitor.observation;

import org.hswebframework.web.id.IDGenerator;
import org.jetlinks.core.monitor.recorder.ActionRecorder;
import org.jetlinks.core.monitor.recorder.Recorder;
import org.reactivestreams.Subscription;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.CorePublisher;
import reactor.core.CoreSubscriber;
import reactor.core.Disposable;
import reactor.core.Exceptions;
import reactor.core.Scannable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Operators;
import reactor.util.context.Context;
import reactor.util.context.ContextView;

import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 基于 Recorder 的执行观测工具，不改变 Monitor 的能力接口。
 * 每次订阅从 Context 读取可选的 recorder/provider，显式 recorder 优先；provider 可回退到进程默认。
 * 没有观测绑定时只执行原业务；仅有原记录器时保留记录并跳过详细提取。
 * 不额外订阅、重试、创建 span 或管理后台队列，不提供业务提交或持久化保证。
 *
 * @since 1.3.3
 * @see RecorderProvider
 * @see ObservationSpec
 */
public final class Observations {

    private static final Logger LOGGER = LoggerFactory.getLogger(Observations.class);

    private static final AtomicReference<ProviderRegistration> DEFAULT_PROVIDER = new AtomicReference<>();

    private Observations() {
    }

    /**
     * 注册进程默认的接收端选择工厂，供 HTTP、消息、定时任务等入口共同使用。
     * Context 中的 provider（包括 disabled）优先，每次订阅仍独立调用 select。
     * 后注册替换前注册；关闭句柄只清理自己的注册，不恢复旧工厂，也不中断在途观测。
     * 装配方负责随容器关闭释放句柄，工厂必须线程安全且不能缓存调用方身份或活动 action。
     *
     * @param provider 本地非阻塞工厂，不可为 null，不参与集群传输
     * @return 本次注册的释放句柄；被替换后视为已释放
     * @since 1.3.3
     * @see RecorderProvider#select(String, ContextView)
     */
    public static Disposable registerDefaultProvider(RecorderProvider provider) {
        ProviderRegistration registration = new ProviderRegistration(Objects.requireNonNull(provider, "provider"));
        DEFAULT_PROVIDER.set(registration);
        return registration;
    }

    /**
     * 是否存在需要在本次订阅选择的接收策略，供无原Recorder的入口跳过交接对象。
     * 内置disabled覆盖进程默认；true不保证策略会返回实际接收端。
     */
    public static boolean hasProvider(ContextView context) {
        if (context.hasKey(RecorderProvider.class)) return context.get(RecorderProvider.class) != RecorderProvider.disabled();
        ProviderRegistration registration = DEFAULT_PROVIDER.get();
        return registration != null && registration.provider != RecorderProvider.disabled();
    }

    /**
     * 从订阅 Context 获取可选的记录器，观察原操作生命周期；没有观测能力时仅执行业务。
     *
     * @param action    稳定且非空白的操作名
     * @param operation 原业务操作，仅在订阅时调用，不得返回 null
     * @param <T>       原业务输出类型
     * @return 保持原值、错误、空结果和取消语义的惰性 Mono
     * @since 1.3.3
     * @see RecorderProvider
     */
    public static <T> Mono<T> observeMono(String action, Supplier<? extends Mono<T>> operation) {
        Objects.requireNonNull(operation, "operation");
        return observeMono(ObservationSpec.<Void, T>of(action), null, ignored -> operation.get());
    }

    /**
     * 从订阅 Context 的 Recorder.class 读取原记录器，缺省为 noop；不查找 Monitor。
     * provider 可独立贡献附加接收端，两者均未启用时不运行提取或创建 action。
     *
     * @param spec      来源本地的不可变提取配置，不能为 null
     * @param input     实际业务输入，可以为 null，由业务操作和提取器解释
     * @param operation 原业务操作，仅在订阅时调用，不得返回 null
     * @param <I>       实际业务输入类型
     * @param <O>       原业务输出类型
     * @return 保持原值、错误、空结果和取消语义的惰性 Mono
     * @since 1.3.3
     * @see #observeMono(Recorder, ObservationSpec, Object, Function)
     */
    public static <I, O> Mono<O> observeMono(ObservationSpec<I, O> spec,
                                           I input,
                                           Function<? super I, ? extends Mono<O>> operation) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(operation, "operation");
        return ObservedMono.create(null, spec, input, operation);
    }

    /**
     * 按订阅观察原操作生命周期，非 fatal 记录故障不改变业务信号。
     *
     * @param recorder  原记录器，优先于 Context 中的记录器；非空且工厂须返回未启动的新 action
     * @param action    稳定且非空白的操作名
     * @param operation 原业务操作，仅在订阅时调用，不得返回 null
     * @param <T>       原业务输出类型
     * @return 保持原值、错误、空结果和取消语义的惰性 Mono
     * @since 1.3.3
     */
    public static <T> Mono<T> observeMono(Recorder recorder, String action,
                                        Supplier<? extends Mono<T>> operation) {
        Objects.requireNonNull(operation, "operation");
        return observeMono(recorder, ObservationSpec.<Void, T>of(action), null, ignored -> operation.get());
    }

    /**
     * 一次包装原业务操作，详细提取仅在本次订阅的 provider 选择启用时执行。
     * 原或附加 action 独立创建和终结，元数据、provider 及记录回调的非 fatal 故障被隔离。
     *
     * @param recorder  原记录器，优先于 Context 中的记录器；非空且工厂须返回未启动的新 action
     * @param spec      来源本地的不可变提取配置，不能为 null
     * @param input     实际业务输入，可以为 null，由业务操作和提取器解释
     * @param operation 原业务操作，仅在订阅时调用，不得返回 null
     * @param <I>       实际业务输入类型
     * @param <O>       原业务输出类型
     * @return 保持原值、错误、空结果和取消语义的惰性 Mono
     * @since 1.3.3
     */
    public static <I, O> Mono<O> observeMono(Recorder recorder,
                                           ObservationSpec<I, O> spec,
                                           I input,
                                           Function<? super I, ? extends Mono<O>> operation) {
        Objects.requireNonNull(recorder, "recorder");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(operation, "operation");
        // 可重订阅 Publisher 只能复用配置，不能复用已终结的 action 或策略选择。
        return ObservedMono.create(recorder, spec, input, operation);
    }

    /**
     * 从订阅 Context 观察一次多值操作；每次订阅创建一条操作记录，不收集或缓存输出。
     * 持续消息流应在原消息、窗口或批次内部使用此入口。
     *
     * @param action 稳定且非空白的操作名
     * @param operation 订阅时调用的原多值操作，不得返回 null
     * @param <T> 原业务输出类型
     * @return 保持背压、原值、终止和取消语义的惰性 Flux
     * @since 1.3.3
     */
    public static <T> Flux<T> observeFlux(String action, Supplier<? extends Flux<T>> operation) {
        Objects.requireNonNull(operation, "operation");
        return observeFlux(ObservationSpec.<Void, T>of(action), null, ignored -> operation.get());
    }

    /**
     * 按实际订阅观察多值操作。onOutput 逐值调用且共享本次提取预算；输出不证明持久化或业务成功。
     *
     * @param spec 不可变的来源提取配置
     * @param input 实际业务输入
     * @param operation 订阅时调用的原操作，不得返回 null
     * @param <I> 实际输入类型
     * @param <O> 原业务输出类型
     * @return 保持背压、部分输出后错误及取消的 Flux
     * @since 1.3.3
     */
    public static <I, O> Flux<O> observeFlux(ObservationSpec<I, O> spec, I input,
                                           Function<? super I, ? extends Flux<O>> operation) {
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(operation, "operation");
        return ObservedFlux.create(null, spec, input, operation);
    }

    /**
     * 使用显式原记录器观察多值操作，优先于 Context 中的记录器；工厂须返回未启动的新 action。
     *
     * @param recorder 原记录器
     * @param action 稳定且非空白的操作名
     * @param operation 订阅时调用的原多值操作
     * @param <T> 原业务输出类型
     * @return 保持原多值信号与取消的 Flux
     * @since 1.3.3
     */
    public static <T> Flux<T> observeFlux(Recorder recorder, String action,
                                         Supplier<? extends Flux<T>> operation) {
        Objects.requireNonNull(operation, "operation");
        return observeFlux(recorder, ObservationSpec.<Void, T>of(action), null, ignored -> operation.get());
    }

    /**
     * 显式记录器版本的多值观察，原/附加接收端只订阅业务一次，独立保留原生父子与生命周期。
     *
     * @param recorder 原记录器，工厂须返回未启动的新 action
     * @param spec 不可变的来源提取配置
     * @param input 实际业务输入
     * @param operation 订阅时调用的原操作
     * @param <I> 实际输入类型
     * @param <O> 原业务输出类型
     * @return 保持原信号和背压的惰性 Flux
     * @since 1.3.3
     */
    public static <I, O> Flux<O> observeFlux(Recorder recorder, ObservationSpec<I, O> spec, I input,
                                           Function<? super I, ? extends Flux<O>> operation) {
        Objects.requireNonNull(recorder, "recorder");
        Objects.requireNonNull(spec, "spec");
        Objects.requireNonNull(operation, "operation");
        return ObservedFlux.create(recorder, spec, input, operation);
    }

    private static final class ObservedMono<I, O> extends Mono<O> implements Supplier<Mono<O>>, Scannable {
        private final Recorder recorder;
        private final ObservationSpec<I, O> spec;
        private final I input;
        private final Function<? super I, ? extends Mono<O>> operation;

        private static <I, O> Mono<O> create(Recorder recorder, ObservationSpec<I, O> spec, I input,
                                            Function<? super I, ? extends Mono<O>> operation) {
            // 在订阅时适配，保留组装后启用的Reactor上下文传播能力。
            return Mono.defer(new ObservedMono<>(recorder, spec, input, operation));
        }

        private ObservedMono(Recorder recorder, ObservationSpec<I, O> spec, I input,
                             Function<? super I, ? extends Mono<O>> operation) {
            this.recorder = recorder;
            this.spec = spec;
            this.input = input;
            this.operation = operation;
        }

        @Override
        public Mono<O> get() {
            return Mono.fromDirect(this);
        }

        @Override
        public void subscribe(CoreSubscriber<? super O> actual) {
            Observations.subscribe(recorder, spec, input, operation, actual, true);
        }

        @Override
        public Object scanUnsafe(Attr key) {
            if (key == Attr.NAME) return spec.action();
            if (key == Attr.RUN_STYLE) return Attr.RunStyle.SYNC;
            return null;
        }
    }

    private static final class ObservedFlux<I, O> extends Flux<O> implements Supplier<Flux<O>>, Scannable {
        private final Recorder recorder;
        private final ObservationSpec<I, O> spec;
        private final I input;
        private final Function<? super I, ? extends Flux<O>> operation;

        private static <I, O> Flux<O> create(Recorder recorder, ObservationSpec<I, O> spec, I input,
                                            Function<? super I, ? extends Flux<O>> operation) {
            return Flux.defer(new ObservedFlux<>(recorder, spec, input, operation));
        }

        private ObservedFlux(Recorder recorder, ObservationSpec<I, O> spec, I input,
                             Function<? super I, ? extends Flux<O>> operation) {
            this.recorder = recorder;
            this.spec = spec;
            this.input = input;
            this.operation = operation;
        }

        @Override
        public Flux<O> get() {
            return Flux.from(this);
        }

        @Override
        public void subscribe(CoreSubscriber<? super O> actual) {
            Observations.subscribe(recorder, spec, input, operation, actual, false);
        }

        @Override
        public Object scanUnsafe(Attr key) {
            if (key == Attr.NAME) return spec.action();
            if (key == Attr.RUN_STYLE) return Attr.RunStyle.SYNC;
            return null;
        }
    }

    private static <I, O> void subscribe(Recorder recorder, ObservationSpec<I, O> spec, I input,
                                         Function<? super I, ? extends CorePublisher<O>> operation,
                                         CoreSubscriber<? super O> actual, boolean mono) {
        Context context = actual.currentContext();
        CoreSubscriber<? super O> subscriber = actual;
        CorePublisher<O> source;
        try {
            Observation<O> observation = prepare(recorder == null ? recorder(context) : recorder, spec, input, context);
            if (observation != null) subscriber = new ObservationSubscriber<>(actual, observation, spec, input, context, mono);
            source = Objects.requireNonNull(operation.apply(input), "operation returned null");
        } catch (Throwable error) {
            Operators.error(subscriber, Operators.onOperatorError(error, subscriber.currentContext()));
            return;
        }
        source.subscribe(subscriber);
    }

    private static final class ObservationSubscriber<I, O> extends AtomicReference<Subscription>
        implements CoreSubscriber<O>, Subscription, Scannable {
        private final CoreSubscriber<? super O> actual;
        private final Observation<O> observation;
        private final ObservationSpec<I, O> spec;
        private final I input;
        private final Context context;
        private final boolean mono;

        private ObservationSubscriber(CoreSubscriber<? super O> actual, Observation<O> observation,
                                      ObservationSpec<I, O> spec, I input, Context context, boolean mono) {
            this.actual = actual;
            this.observation = observation;
            this.spec = spec;
            this.input = input;
            this.context = observation.context(context);
            this.mono = mono;
        }

        @Override
        public Context currentContext() {
            return context;
        }

        @Override
        public Object scanUnsafe(Attr key) {
            if (key == Attr.ACTUAL) return actual;
            if (key == Attr.PARENT) return get();
            if (key == Attr.RUN_STYLE) return Attr.RunStyle.SYNC;
            return null;
        }

        @Override
        public void onSubscribe(Subscription subscription) {
            if (Operators.validate(get(), subscription) && compareAndSet(null, subscription)) {
                observation.action.start(context);
                actual.onSubscribe(this);
            }
        }

        @Override
        public void onNext(O value) {
            if (get() == Operators.cancelledSubscription()) {
                Operators.onNextDropped(value, context);
                return;
            }
            try {
                if (observation.capture != null && spec.outputWriter() != null) observation.capture.output(value, spec.outputWriter());
                // Mono成功提取先于下游收到值，保留doOnSuccess的顺序。
                if (mono) finish();
                observation.action.value(value);
                actual.onNext(value);
            } catch (Throwable error) {
                onError(Operators.onOperatorError(get(), error, value, context));
            }
        }

        @Override
        public void onComplete() {
            if (getAndSet(Operators.cancelledSubscription()) != Operators.cancelledSubscription()) {
                finish();
                observation.action.complete();
                actual.onComplete();
            }
        }

        @Override
        public void onError(Throwable error) {
            if (getAndSet(Operators.cancelledSubscription()) != Operators.cancelledSubscription()) {
                finish();
                observation.action.error(error);
                actual.onError(error);
            } else Operators.onErrorDropped(error, context);
        }

        @Override
        public void request(long n) {
            if (Operators.validate(n)) get().request(n);
        }

        @Override
        public void cancel() {
            Subscription upstream = getAndSet(Operators.cancelledSubscription());
            if (upstream != Operators.cancelledSubscription()) {
                // 先冻结证据，再传播取消；原接收端仍在来源取消后终结。
                finish();
                try { upstream.cancel(); }
                finally { observation.action.cancel(); }
            }
        }

        private void finish() {
            if (observation.capture != null && spec.finalWriter() != null) observation.capture.finish(input, spec.finalWriter());
        }
    }

    private static <I, O> Observation<O> prepare(Recorder recorder, ObservationSpec<I, O> spec,
                                                I input, ContextView context) {
        Selection selection = select(spec.action(), context);
        if (recorder == Recorder.noop() && selection.value.additionalRecorder() == Recorder.noop()) {
            // 空路径直接订阅原业务，不创建生命周期订阅者或提取状态。
            return null;
        }
        Recorder selected = Recorder.combine(recorder, selection.value.additionalRecorder());
        Scope scope = context.getOrDefault(Scope.class, null);
        if (scope != null) {
            selected = Recorder.withParent(selected, scope.action);
        }
        ActionRecorder<O> action = selected.action(spec.action());
        if (action == ActionRecorder.<O>noop()) {
            return null;
        }
        ObservationReference reference = new ObservationReference(IDGenerator.RANDOM.generate());
        action.tag(ObservationKeys.EXECUTION_ID, reference.executionId());
        ObservationReference.current(context).ifPresent(parent ->
            action.tag(ObservationKeys.PARENT_EXECUTION_ID, parent.executionId()));
        ObservationSource.current(context).ifPresent(source -> action
            .tag(ObservationKeys.SOURCE_TYPE, source.type())
            .tag(ObservationKeys.SOURCE_ID, source.id()));
        action.tag(ObservationKeys.METADATA_STATUS, selection.failed
            ? ObservationKeys.FAILED
            : selection.value.captureMetadata() ? ObservationKeys.CAPTURED : ObservationKeys.NOT_REQUESTED);
        if (selection.value.policyVersion() != null) {
            action.tag(ObservationKeys.POLICY_VERSION, selection.value.policyVersion());
        }
        Capture capture = null;
        if (selection.value.captureMetadata() && (spec.inputWriter() != null || spec.outputWriter() != null || spec.finalWriter() != null)) {
            capture = new Capture(action, spec.finalWriter() != null);
            capture.write(input, spec.inputWriter());
        }
        return new Observation<>(action, reference, capture);
    }

    // 作用域仅安装到 operation 内部，不把 action、接收端或可变状态传到远端。
    private record Scope(ActionRecorder<?> action) {
    }

    private record Observation<T>(ActionRecorder<T> action, ObservationReference reference, Capture capture) {
        private Context context(Context context) {
            return context.put(Scope.class, new Scope(action)).put(ObservationReference.class, reference);
        }
    }

    private static Recorder recorder(ContextView context) {
        try {
            return context.getOrDefault(Recorder.class, Recorder.noop());
        } catch (Throwable error) {
            report("context recorder", error);
            return Recorder.noop();
        }
    }

    private static Selection select(String action, ContextView context) {
        try {
            RecorderProvider provider = context.getOrDefault(RecorderProvider.class, null);
            if (provider == null) {
                ProviderRegistration registration = DEFAULT_PROVIDER.get();
                provider = registration == null ? RecorderProvider.disabled() : registration.provider;
            }
            if (provider == RecorderProvider.disabled()) {
                return Selection.DISABLED;
            }
            RecorderSelection selection = Objects.requireNonNull(provider.select(action, context), "selection");
            return selection == RecorderSelection.disabled() ? Selection.DISABLED : new Selection(selection, false);
        } catch (Throwable error) {
            report("provider selection", error);
            return Selection.FAILED;
        }
    }

    private static void report(String phase, Throwable error) {
        Exceptions.throwIfFatal(error);
        LOGGER.warn("Monitor observation failed during {}", phase, error);
    }

    private static final class ProviderRegistration implements Disposable {
        private final RecorderProvider provider;

        private ProviderRegistration(RecorderProvider provider) {
            this.provider = provider;
        }

        @Override
        public void dispose() {
            // 比较注册身份而非 provider，旧句柄不能清掉同一工厂的新注册。
            DEFAULT_PROVIDER.compareAndSet(this, null);
        }

        @Override
        public boolean isDisposed() {
            return DEFAULT_PROVIDER.get() != this;
        }
    }

    private record Selection(RecorderSelection value, boolean failed) {
        private static final Selection DISABLED = new Selection(RecorderSelection.disabled(), false);
        private static final Selection FAILED = new Selection(RecorderSelection.disabled(), true);
    }

    private static final class Capture {
        private final boolean hasFinal;
        private boolean ended;
        private final ActionRecorder<?> action;
        private final MetadataBuffer.Budget budget = new MetadataBuffer.Budget();
        private boolean failed;
        private boolean exhausted;
        private boolean outputFailed;

        private Capture(ActionRecorder<?> action, boolean hasFinal) {
            this.action = action;
            this.hasFinal = hasFinal;
        }

        private synchronized <T> void finish(T input, BiConsumer<? super T, RecordMetadata> writer) {
            if (!ended) { ended = true; write(input, writer); }
        }

        private <T> void output(T value, BiConsumer<? super T, RecordMetadata> writer) {
            if (hasFinal) {
                // 取消可与最后一次输出竞争，预算和提取不能跨越终态写入。
                synchronized (this) { if (!ended) outputValue(value, writer); }
            } else outputValue(value, writer);
        }

        private <T> void outputValue(T value, BiConsumer<? super T, RecordMetadata> writer) {
            if (!outputFailed) {
                outputFailed = !write(value, writer);
            }
        }

        private <T> boolean write(T value, BiConsumer<? super T, RecordMetadata> writer) {
            if (exhausted || writer == null) {
                return !exhausted;
            }
            try {
                MetadataBuffer buffer = new MetadataBuffer();
                writer.accept(value, buffer);
                buffer.commit(action, budget);
                return true;
            } catch (Throwable error) {
                report("metadata extraction", error);
                String status = error instanceof MetadataBuffer.LimitExceeded
                    ? ObservationKeys.TRUNCATED : ObservationKeys.FAILED;
                // 单个输入回调越界不会消耗预算，仍允许输出提取其有效引用。
                exhausted = error instanceof MetadataBuffer.LimitExceeded && budget.exhausted();
                // 后续成功不能掩盖此前已知的缺口；普通失败比预算裁剪优先。
                if (!failed || ObservationKeys.FAILED.equals(status)) {
                    action.tag(ObservationKeys.METADATA_STATUS, status);
                }
                failed = true;
                return false;
            }
        }
    }
}
