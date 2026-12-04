package org.jetlinks.core.monitor;

import org.jetlinks.core.Key;
import org.jetlinks.core.monitor.observation.*;
import org.jetlinks.core.monitor.recorder.*;
import org.junit.Test;
import org.reactivestreams.Publisher;
import reactor.core.publisher.*;
import reactor.test.StepVerifier;
import reactor.test.util.RaceTestUtils;
import reactor.util.context.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class ObservationOperatorTest {
    private static final Key<Integer> FINAL = Key.intKey("final");

    private static Context capture(Recorder recorder) {
        return Context.of(RecorderProvider.class,
            (RecorderProvider) (action, context) -> RecorderSelection.capture(recorder, "test"));
    }

    @Test
    public void monoAndFluxRemainVisibleToReactorAssemblyHooks() {
        var assembled = new ArrayList<Publisher<?>>();
        Hooks.onEachOperator("observation-test", publisher -> { assembled.add(publisher); return publisher; });
        try {
            var mono = Observations.observeMono("hook.mono", () -> Mono.just(7));
            var flux = Observations.observeFlux("hook.flux", () -> Flux.just(1, 2));
            assertTrue(assembled.contains(mono));
            assertTrue(assembled.contains(flux));
            StepVerifier.create(mono).expectNext(7).verifyComplete();
            StepVerifier.create(flux).expectNext(1, 2).verifyComplete();
        } finally { Hooks.resetOnEachOperator("observation-test"); }
    }

    @Test
    public void cancellationFreezesBeforeSourceCancellationAndClosesAfterIt() {
        for (boolean mono : new boolean[]{false, true}) {
            var sourceCancels = new AtomicInteger();
            var sourceCancelsAtClose = new AtomicInteger(-1);
            var finalCalls = new AtomicInteger();
            var records = new RecordingTestSupport.TestRecorder() {
                @Override void fail(String phase) {
                    if (phase.equals("cancel")) sourceCancelsAtClose.set(sourceCancels.get());
                }
            };
            var spec = ObservationSpec.<String, Integer>of("cancel").onFinally((input, metadata) -> {
                finalCalls.incrementAndGet(); metadata.attribute(FINAL, sourceCancels.get());
            });
            Publisher<Integer> observed = mono
                ? Observations.observeMono(spec, "input", ignored -> Mono.<Integer>never().doOnCancel(sourceCancels::incrementAndGet))
                : Observations.observeFlux(spec, "input", ignored -> Flux.<Integer>never().doOnCancel(sourceCancels::incrementAndGet));
            StepVerifier.create(Flux.from(observed).contextWrite(capture(records))).thenCancel().verify();
            assertEquals(1, sourceCancels.get());
            assertEquals(1, sourceCancelsAtClose.get());
            assertEquals(1, finalCalls.get());
            assertEquals(1, records.records.size());
            assertEquals(0, records.records.get(0).getAttributes().get("final"));
            assertTrue(records.records.get(0).isCancel());
        }
    }

    @Test
    public void monoExtractsOutputAndFinalBeforeDownstreamCanCancelOnTheValue() {
        var sequence = new ArrayList<String>();
        var spec = ObservationSpec.<Void, Integer>of("mono")
            .onOutput((value, metadata) -> sequence.add("output"))
            .onFinally((input, metadata) -> sequence.add("final"));
        try (var records = InMemoryRecorder.factory(Set.of(), Set.of(), 1).get()) {
            StepVerifier.create(Observations.observeMono(spec, null, ignored -> Mono.just(7))
                .doOnNext(value -> { assertEquals(List.of("output", "final"), sequence); sequence.add("next"); })
                .contextWrite(capture(records)))
                .expectNext(7).thenCancel().verify();
            assertEquals(List.of("output", "final", "next"), sequence);
        }
    }

    @Test
    public void fluxForwardsDemandWithoutPrefetchAndScopesContextToTheSource() {
        var requests = new ArrayList<Long>();
        var produced = new AtomicInteger();
        var records = new RecordingTestSupport.TestRecorder();
        var source = Observations.observeFlux("demand", () -> Flux.deferContextual(context -> {
            assertEquals("alice", context.get("actor"));
            assertTrue(ObservationReference.current(context).isPresent());
            return Flux.range(1, 5).doOnRequest(requests::add).doOnNext(value -> produced.incrementAndGet());
        })).contextWrite(capture(records).put("actor", "alice"));
        StepVerifier.create(source, 0)
            .expectAccessibleContext().contains("actor", "alice").then()
            .then(() -> assertEquals(0, produced.get()))
            .thenRequest(1).expectNext(1)
            .then(() -> assertEquals(1, produced.get()))
            .thenRequest(2).expectNext(2, 3).thenCancel().verify();
        assertEquals(List.of(1L, 2L), requests);
        assertEquals(3, produced.get());
        assertEquals(3L, records.records.get(0).getValueCount());
        assertTrue(records.records.get(0).isCancel());
    }

    @Test
    public void synchronousSupplierFailurePublishesFinalMetadataAndPreservesTheError() {
        for (boolean mono : new boolean[]{false, true}) {
            var error = new IllegalStateException("source construction failed");
            var calls = new AtomicInteger();
            var spec = ObservationSpec.<Void, Integer>of("supplier")
                .onFinally((input, metadata) -> metadata.attribute(FINAL, calls.incrementAndGet()));
            try (var records = InMemoryRecorder.factory(Set.of(), Set.of("final"), 1).get()) {
                Publisher<Integer> observed = mono
                    ? Observations.observeMono(spec, null, ignored -> { throw error; })
                    : Observations.observeFlux(spec, null, ignored -> { throw error; });
                StepVerifier.create(Flux.from(observed).contextWrite(capture(records)))
                    .expectErrorMatches(actual -> actual == error).verify();
                assertEquals(1, calls.get());
                var record = records.snapshot().actions().get(0);
                assertEquals(InMemoryRecorder.Status.failed, record.status());
                assertEquals(1, record.attributes().get("final"));
            }
        }
    }

    @Test
    public void cancelAndCompletionRacePublishesOneFinalSnapshot() {
        for (boolean mono : new boolean[]{false, true}) {
            for (int i = 0; i < 100; i++) {
                var calls = new AtomicInteger();
                var spec = ObservationSpec.<Void, Integer>of("race")
                    .onFinally((input, metadata) -> metadata.attribute(FINAL, calls.incrementAndGet()));
                try (var records = InMemoryRecorder.factory(Set.of(), Set.of("final"), 1).get()) {
                    var source = Sinks.<Integer>one();
                    var subscription = (mono
                        ? Observations.observeMono(spec, null, ignored -> source.asMono()).flux()
                        : Observations.observeFlux(spec, null, ignored -> source.asMono().flux()))
                        .contextWrite(capture(records)).subscribe();
                    RaceTestUtils.race(subscription::dispose, source::tryEmitEmpty);
                    assertEquals(1, calls.get());
                    var record = records.snapshot().actions().get(0);
                    assertTrue(record.status() == InMemoryRecorder.Status.cancelled || record.status() == InMemoryRecorder.Status.completed);
                    assertEquals(1, record.attributes().get("final"));
                }
            }
        }
    }
}
