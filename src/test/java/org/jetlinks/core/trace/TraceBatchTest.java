package org.jetlinks.core.trace;

import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.context.Context;
import io.opentelemetry.context.ContextKey;
import io.opentelemetry.sdk.OpenTelemetrySdk;
import io.opentelemetry.sdk.trace.ReadWriteSpan;
import io.opentelemetry.sdk.trace.ReadableSpan;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import io.opentelemetry.sdk.trace.SpanProcessor;
import io.opentelemetry.sdk.trace.data.SpanData;
import org.jetlinks.core.trace.data.SpanDataInfo;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.util.context.ContextView;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class TraceBatchTest {

    private final Map<String, SpanData> spans = new HashMap<>();
    private final OpenTelemetry previous = TraceHolder.telemetry();
    private final OpenTelemetrySdk sdk = OpenTelemetrySdk.builder()
        .setTracerProvider(SdkTracerProvider.builder().addSpanProcessor(new SpanProcessor() {
            public boolean isStartRequired() { return false; }
            public boolean isEndRequired() { return true; }
            public void onStart(Context parent, ReadWriteSpan span) { }
            public void onEnd(ReadableSpan span) { spans.put(span.getName(), span.toSpanData()); }
        }).build()).build();

    @Before
    public void setup() {
        TraceHolder.setup(sdk);
    }

    @After
    public void close() {
        TraceHolder.setup(previous == OpenTelemetry.noop() ? null : previous);
        sdk.close();
    }

    @Test
    public void separateOnlyLocallyDerivedSpans() {
        var key = ContextKey.<String>named("opaque");
        var tenant = new Object();
        Mono<Boolean> check = Mono.deferContextual(ctx -> {
            ContextView common = TraceHolder.batchContext(ctx);
            assertSame(tenant, common.get("tenant"));
            Context original = ctx.get(Context.class);
            var changed = reactor.util.context.Context.of(ctx).put(Context.class, original.with(key, "value"));
            assertSame(changed, TraceHolder.batchContext(changed));
            return Mono.just(ctx != common);
        }).as(MonoTracer.create("nested")).flux().as(FluxTracer.create("outer"))
          .single().contextWrite(ctx -> ctx.put("tenant", tenant));

        assertTrue(check.block());
        assertFalse(check.contextWrite(ctx -> ctx.put(Context.class, Context.root().with(key, "private"))).block());
    }

    @Test
    public void recognizeNewSubscriptionStartedFromAnotherTracedSignal() {
        Mono<Boolean> next = Mono.deferContextual(ctx -> Mono.just(TraceHolder.batchContext(ctx) != ctx))
                                 .as(MonoTracer.create("next"));
        // flatMap 补充并发时，下一次订阅可能从前一个任务的回调线程发起。
        assertTrue(Mono.just(1).as(MonoTracer.create("previous")).flatMap(value -> next).block());
        var key = ContextKey.<String>named("private");
        try (var ignored = Context.root().with(key, "value").makeCurrent()) {
            assertFalse(Mono.just(1).as(MonoTracer.create("external")).flatMap(value -> next).block());
            assertEquals("value", Context.current().get(key));
        }
    }

    @Test
    public void trackBatchAndRestoreEachSignal() {
        Map<String, ContextView> callers = new HashMap<>();
        Sinks.Empty<Void> ready = Sinks.empty();
        Mono<Map<String, Integer>> shared = ready.asMono().then(Mono.defer(() ->
            TraceHolder.traceBatch("batch", List.copyOf(callers.values()),
                                   Flux.just(1).as(FluxTracer.create("sql")))
                .collectMap(value -> "hit")
                .contextWrite(ignored -> reactor.util.context.Context.of(TraceHolder.batchContext(callers.get("hit"))))
        )).cache();

        var results = Flux.just("hit", "empty", "error").flatMap(name -> Mono.deferContextual(ctx -> {
            callers.put(name, ctx);
            Mono<Integer> row = shared.mapNotNull(rows -> rows.get(name));
            if (name.equals("error")) {
                row = row.then(Mono.error(new IllegalStateException("failed")));
            }
            return TraceHolder.replay(row, ctx).materialize().map(signal -> {
                assertSame(Span.fromContext(ctx.get(Context.class)), Span.current());
                return signal;
            });
        }).as(MonoTracer.create(name))).collectList().toFuture();

        try (var ignored = callers.get("hit").get(Context.class).makeCurrent()) {
            ready.tryEmitEmpty();
            assertSame(Span.fromContext(callers.get("hit").get(Context.class)), Span.current());
        }
        assertEquals(1, results.join().stream().filter(s -> s.isOnNext()).count());
        assertEquals(1, results.join().stream().filter(s -> s.isOnComplete()).count());
        assertEquals(1, results.join().stream().filter(s -> s.isOnError()).count());
        SpanData batch = spans.get("batch");
        assertFalse(batch.getParentSpanContext().isValid());
        assertEquals(batch.getSpanId(), spans.get("sql").getParentSpanId());
        assertEquals(3, batch.getLinks().size());
        callers.forEach((name, ctx) -> {
            assertTrue(batch.getLinks().stream().anyMatch(link -> link.getSpanContext().equals(ctx.get(SpanContext.class))));
            var event = SpanDataInfo.of(spans.get(name)).getEvent("batch").orElseThrow();
            assertEquals(batch.getTraceId(), event.getAttribute("batch.trace_id").orElseThrow());
            assertEquals(batch.getSpanId(), event.getAttribute("batch.span_id").orElseThrow());
        });
    }
}
