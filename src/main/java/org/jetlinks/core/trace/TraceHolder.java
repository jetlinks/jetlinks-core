package org.jetlinks.core.trace;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.context.Scope;
import io.opentelemetry.context.propagation.ContextPropagators;
import io.opentelemetry.context.propagation.TextMapGetter;
import io.opentelemetry.context.propagation.TextMapPropagator;
import org.apache.commons.collections.MapUtils;
import org.jetlinks.core.topic.Topic;
import org.jetlinks.core.utils.ReactorHooks;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.function.Consumer3;
import reactor.util.context.ContextView;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 基于<a href="https://github.com/open-telemetry/opentelemetry-java/">OpenTelemetry</a>链路追踪工具类，
 * 用于进行响应式链路追踪的常用.
 * 支持动态全局开启关闭追踪,支持开启禁用特定的spanName,spanName支持类似url的洗粒度控制.
 *
 * @author zhouhao
 * @see MonoTracer
 * @see FluxTracer
 * @since 1.2
 */
public class TraceHolder {

    private TraceHolder() {
    }

    static {
        // 传递链路追踪上下文
        ReactorHooks
            .hookBlocking(mono -> mono
                .contextWrite(reactor.util.context.Context.of(Context.class,
                                                              Context.current())));
    }

    static final ContextKey<CharSequence> SPAN_NAME = ContextKey.named("spanName");

    // 仅标记由本地追踪器从 root 创建的上下文。添加任何外部键都会返回未标记的原生 Context。
    private record TraceContext(Context delegate) implements Context {
        @Override
        public <V> V get(ContextKey<V> key) {
            return delegate.get(key);
        }

        @Override
        public <V> Context with(ContextKey<V> key, V value) {
            return delegate.with(key, value);
        }
    }

    static Context withSpan(Context parent, Context named, Span span) {
        Context child = span.storeInContext(named);
        return parent == Context.root() || parent instanceof TraceContext ? new TraceContext(child) : child;
    }

    /**
     * 仅分离本地追踪器创建的有效 Span，保留其他全部键。返回原对象时不得分离追踪信息。
     * 调用方仍需校验业务上下文和事务是否允许共享操作。
     */
    public static ContextView batchContext(ContextView caller) {
        Context ctx = caller.getOrDefault(Context.class, null);
        if (!(ctx instanceof TraceContext)) {
            return caller;
        }
        Span span = Span.fromContext(ctx);
        if (!span.isRecording() || span.getSpanContext() != caller.getOrDefault(SpanContext.class, null)) {
            return caller;
        }
        // 显式指定根，防止使用触发发批线程的当前 Span。
        return reactor.util.context.Context.of(caller)
            .delete(SpanContext.class)
            .put(Context.class, Context.root());
    }

    /** 在共享操作上关联各条请求，并在请求上留下可由本地追踪存储读取的批次引用。 */
    public static <T> Flux<T> traceBatch(String name, Collection<ContextView> callers, Flux<T> source) {
        return Flux.deferContextual(ctx -> {
            SpanContext batch = ctx.getOrDefault(SpanContext.class, null);
            if (batch != null && batch.isValid()) {
                Attributes ref = Attributes.of(AttributeKey.stringKey("batch.trace_id"), batch.getTraceId(),
                                               AttributeKey.stringKey("batch.span_id"), batch.getSpanId());
                for (ContextView caller : callers) {
                    Span.fromContext(caller.get(Context.class)).addEvent(name, ref);
                }
            }
            return source;
        }).as(FluxTracer.create(name, builder -> {
            for (ContextView caller : callers) {
                builder.addLink(caller.get(SpanContext.class));
            }
        }));
    }

    /** 向原订阅者分发值、空完成或错误时，同步调用也应看到自己的追踪上下文。 */
    public static <T> Mono<T> replay(Mono<T> source, ContextView caller) {
        Context ctx = caller.getOrDefault(Context.class, null);
        if (ctx == null) {
            return source;
        }
        return source.materialize().flatMap(signal -> Mono.create(sink -> {
            try (Scope ignored = ctx.makeCurrent()) {
                if (signal.isOnError()) {
                    sink.error(signal.getThrowable());
                } else {
                    sink.success(signal.get());
                }
            }
        }));
    }

    //全局应用名: -Dtrace.app.name
    private static String GLOBAL_APP_NAME = System.getProperty("trace.app.name", "default");
    //是否全局开启: -Dtrace.enabled=true
    private static boolean traceEnabled = Boolean.parseBoolean(System.getProperty("trace.enabled", "true"));

    //禁用的spanName
    private static final Topic<String> disabledSpanName = Topic.createRoot();
    //启用的spanName
    private static final Topic<String> enabledSpanName = Topic.createRoot();

    private static OpenTelemetry telemetry;

    public static void setup(OpenTelemetry telemetry) {
        TraceHolder.telemetry = telemetry;
    }

    /**
     * 动态设置全局应用名
     */
    public static void setupGlobalName(String name) {
        GLOBAL_APP_NAME = name;
    }

    /**
     * @return 当前应用名
     */
    public static String appName() {
        return GLOBAL_APP_NAME;
    }

    /**
     * @return 是否全局开启
     */
    public static boolean isEnabled() {
        return traceEnabled && telemetry != null;
    }

    /**
     * @return 是否全局禁用
     */
    public static boolean isDisabled() {
        return telemetry == null || !isEnabled();
    }

    /**
     * 判断指定的spanName是否开启. spanName支持以/分割的树结构,
     * 如: /device/id/operation
     *
     * @param name spanName
     * @return 是否开启
     */
    public static boolean isEnabled(String name) {
        return isEnabled((CharSequence) name);
    }

    /**
     * 判断指定的spanName是否开启. spanName支持以/分割的树结构,
     * 如: /device/id/operation
     *
     * @param name spanName
     * @return 是否开启
     */
    public static boolean isEnabled(CharSequence name) {
        //全局关闭
        if (!traceEnabled) {
            return false;
        }
        AtomicReference<Boolean> enabled = new AtomicReference<>();
        //获取启用的span
        enabledSpanName
            .findTopic(name,
                       enabled,
                       (e, topic) -> {
                           if (!topic.getSubscribers().isEmpty()) {
                               e.set(true);
                           }
                       },
                       (e) -> {
                       });
        if (enabled.get() == null) {
            //获取禁用的span
            disabledSpanName
                .findTopic(name,
                           enabled,
                           (e, topic) -> {
                               if (!topic.getSubscribers().isEmpty()) {
                                   e.set(false);
                               }
                           },
                           (e) -> {
                           });
        }
        if (enabled.get() == null) {
            return true;
        }

        return enabled.get();
    }


    /**
     * 判断指定的spanName是否禁用,与{@link #isEnabled(String)}逻辑相反
     *
     * @param name spanName
     * @return 是否开启
     */
    public static boolean isDisabled(String name) {
        return telemetry == null || !isEnabled(name);
    }

    public static boolean isDisabled(CharSequence name) {
        return telemetry == null || !isEnabled(name);
    }

    /**
     * 全局开启跟踪
     */
    public static void enable() {
        traceEnabled = true;
    }

    /**
     * 全局关闭跟踪
     */
    public static void disable() {
        traceEnabled = false;
    }

    /**
     * 指定handle,开启追踪指定的spanName.
     * <p>
     * spanName支持通配符,比如:{@code   /device/&#42;/name}
     * <p>
     * 在禁用时,需要使用开启时指定的handler进行禁用,或者调用返回值:{@link  Disposable#dispose()}来禁用spanName
     *
     * @param spanName spanName
     * @param handler  handler
     * @return Disposable
     */
    public static Disposable enable(CharSequence spanName, String handler) {
        removeDisabled(spanName, handler);
        Topic<String> subTable = enabledSpanName.append(spanName.toString());
        subTable.subscribe(handler);
        return () -> subTable.unsubscribe(handler);
    }

    public static Disposable enable(String spanName, String handler) {
        return enable((CharSequence) spanName, handler);
    }

    public static Flux<String> getEnabledSpan() {
        return enabledSpanName
            .getAllSubscriber()
            .filter(t -> !t.getSubscribers().isEmpty())
            .map(Topic::getTopic);
    }

    public static Flux<String> getDisabledSpan() {
        return disabledSpanName
            .getAllSubscriber()
            .filter(t -> !t.getSubscribers().isEmpty())
            .map(Topic::getTopic);
    }

    public static void removeEnabled(String spanName, String handler) {
        enabledSpanName
            .getTopic(spanName)
            .ifPresent(topic -> topic.unsubscribe(handler));
    }

    public static void removeEnabled(CharSequence spanName, String handler) {
        removeEnabled(spanName.toString(), handler);
    }

    public static void removeDisabled(String spanName, String handler) {
        disabledSpanName
            .getTopic(spanName)
            .ifPresent(topic -> topic.unsubscribe(handler));
    }

    public static void removeDisabled(CharSequence spanName, String handler) {
        removeDisabled(spanName.toString(), handler);
    }


    /**
     * 指定handler,禁用指定的spanName. 禁用的优先级低于启用.
     * <p>
     * spanName支持通配符,比如:{@code   /device/&#42;/name}
     * <p>
     * 在禁用时,需要使用开启时指定的handler进行禁用,或者调用返回值:{@link  Disposable#dispose()}来禁用spanName
     *
     * @param spanName spanName
     * @param handler  handler
     */
    public static void disable(String spanName, String handler) {
        disabledSpanName
            .append(spanName)
            .subscribe(handler);
        removeEnabled(spanName, handler);
    }

    /**
     * @return 获取当前的OpenTelemetry
     */
    public static OpenTelemetry telemetry() {
        return telemetry == null ? OpenTelemetry.noop() : telemetry;
    }


    /**
     * 使用指定的reactor上下文作为父级上下文,从指定的Map中获取跟踪信息并转换新的reactor上下文信息.
     * 可将转换后上下文应用到reactor操作符中进行链路追踪,如:
     *
     * <pre>{@code
     *
     *    service
     *    .doSomeThing()
     *    //传递追踪上下文到doSomeThing操作中
     *    .contextWrite(readToContext(Context.empty(),headers))
     *
     * }</pre>
     *
     * @param parent  父级上下文
     * @param carrier 追踪信息载体
     * @return 包含跟踪信息的上下文
     * @see io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
     * @see Context
     */
    public static reactor.util.context.Context readToContext(ContextView parent,
                                                             Map<String, ?> carrier) {
        if (TraceHolder.isDisabled() || MapUtils.isEmpty(carrier)) {
            return reactor.util.context.Context.of(parent);
        }
        return readToContext(parent, carrier, MapTextMapGetter.instance());
    }

    /**
     * 使用指定的reactor上下文作为父级上下文,从指定的对象中获取跟踪信息并转换新的reactor上下文信息.
     * 可将转换后上下文应用到reactor操作符中进行链路追踪,如:
     *
     * <pre>{@code
     *
     *    service
     *    .doSomeThing()
     *    //传递追踪上下文到doSomeThing操作中
     *    .contextWrite(readToContext(Context.empty(),data,getter))
     *
     * }</pre>
     *
     * @param parent 父级上下文
     * @param source 源对象
     * @param getter 跟踪信息载体
     * @return 包含跟踪信息的上下文
     * @see io.opentelemetry.api.trace.propagation.W3CTraceContextPropagator
     * @see Context
     */
    public static <T> reactor.util.context.Context readToContext(ContextView parent,
                                                                 T source,
                                                                 TextMapGetter<T> getter) {
        ContextPropagators propagators = TraceHolder.telemetry().getPropagators();
        TextMapPropagator propagator = propagators.getTextMapPropagator();

        Context context = parent.getOrDefault(Context.class, Context.current());
        if (null != context) {
            context = propagator.extract(context, source, getter);
            return reactor.util.context.Context.of(parent)
                                               .put(Context.class, context);
        }
        return reactor.util.context.Context.of(parent);
    }

    /**
     * 写出上下文中的跟踪信息到指定的载体中
     * <pre>{@code
     *
     *    TraceHolder
     *    .writeContextTo(ctx,new HashMap<>(), Map::put)
     *
     * }</pre>
     *
     * @param ctx     上下文
     * @param carrier 跟踪信息载体
     * @param setter  跟踪信息setter
     * @param <T>     载体泛型
     * @return 原始载体
     */
    public static <T> T writeContextTo(ContextView ctx,
                                       T carrier,
                                       Consumer3<T, String, String> setter) {
        if (isDisabled()) {
            return carrier;
        }
        ContextPropagators propagators = TraceHolder.telemetry().getPropagators();
        TextMapPropagator propagator = propagators.getTextMapPropagator();
        Context context = ctx.getOrDefault(Context.class, Context.current());
        if (null != context) {
            propagator.inject(context, carrier, setter::accept);
        }
        return carrier;
    }

    public static <T> T writeTo(T carrier,
                                Consumer3<T, String, String> setter) {
        if (isDisabled()) {
            return carrier;
        }
        ContextPropagators propagators = TraceHolder.telemetry().getPropagators();
        TextMapPropagator propagator = propagators.getTextMapPropagator();
        Context context = Context.current();
        if (null != context) {
            propagator.inject(context, carrier, setter::accept);
        }
        return carrier;
    }

    /**
     * 写出响应式操作符中的上下文到指定的载体中,注意,所有响应式操作符必须组合在一起.否则将无法获取到上下文信息.
     *
     * <pre>{@code
     * public class TraceExchangeFilterFunction implements ExchangeFilterFunction {
     *
     *     @Override
     *     @Nonnull
     *     public Mono<ClientResponse> filter(@Nonnull ClientRequest request,
     *                                        @Nonnull ExchangeFunction next) {
     *      return TraceHolder
     *            .writeContextTo(ClientRequest.from(request),
     *                            ClientRequest.Builder::header)
     *            .flatMap(builder -> next.exchange(builder.build()));
     *     }
     *
     * }
     * }</pre>
     *
     * @param carrier 跟踪信息载体
     * @param setter  跟踪信息setter
     * @param <T>     载体泛型
     * @return Mono
     */
    public static <T> Mono<T> writeContextTo(T carrier, Consumer3<T, String, String> setter) {
        if (isDisabled()) {
            return Mono.just(carrier);
        }
        return Mono
            .deferContextual(ctx -> Mono.just(writeContextTo(ctx, carrier, setter)));
    }

    /**
     * 复制源Map中的跟踪信息到指定的载体.
     * <pre>{@code
     *
     * TraceHolder
     *   .copyContext(request.headers(), message, Message::addHeader)
     *
     * }</pre>
     *
     * @param source  源
     * @param carrier 载体
     * @param setter  跟踪信息setter
     * @param <D>     载体泛型
     * @return 原始载体
     */
    public static <D> D copyContext(Map<String, ?> source,
                                    D carrier,
                                    Consumer3<D, String, String> setter) {
        if (isDisabled()) {
            return carrier;
        }
        return TraceHolder.writeContextTo(
            TraceHolder.readToContext(reactor.util.context.Context.empty(), source),
            carrier,
            setter);
    }

    public static void traceBlocking(String operation, Consumer<ReactiveSpan> task) {
        traceBlocking(operation, span -> {
            task.accept(span);
            return null;
        });
    }

    public static <R> R traceBlocking(String operation, Function<ReactiveSpan, R> function) {
        return traceBlocking(Context.current(), operation, function);
    }

    public static <R> R traceBlocking(CharSequence operation, Function<ReactiveSpan, R> function) {
        return traceBlocking(Context.current(), operation, function);
    }

    public static <R> R traceBlocking(Context context,
                                      CharSequence operation,
                                      Function<ReactiveSpan, R> function) {
        if (isDisabled(operation)) {
            return function.apply(ReactiveSpan.noop());
        }
        Span span = telemetry
            .getTracer(appName())
            .spanBuilder(operation.toString())
            .setParent(context.with(SPAN_NAME, operation))
            .startSpan();
        try (Scope ignored = span.makeCurrent()) {
            return function.apply(ReactiveSpan.wrap(span));
        } catch (Throwable e) {
            span.recordException(e);
            throw e;
        } finally {
            span.end();
        }
    }

    public static <R> R traceBlocking(Context context, String operation, Function<ReactiveSpan, R> function) {
        return traceBlocking(context, (CharSequence) operation, function);
    }

}
