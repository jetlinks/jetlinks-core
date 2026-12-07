package org.jetlinks.core.monitor;

import org.jetlinks.core.Key;
import org.jetlinks.core.monitor.observation.*;
import org.jetlinks.core.monitor.recorder.*;
import org.junit.Test;
import reactor.core.publisher.*;
import reactor.test.StepVerifier;
import reactor.util.context.Context;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class ObservationFinalMetadataTest {
    private static final Key<Integer> FINAL = Key.intKey("final");
    private static Context capture(InMemoryRecorder recorder) {
        return Context.of(RecorderProvider.class, (RecorderProvider) (action, context) -> RecorderSelection.capture(recorder, "test"));
    }

    @Test public void monoFinalMetadataPrecedesCompletionErrorAndCancellationAndIsOncePerSubscription() {
        for (String mode : new String[]{"complete", "empty", "error", "cancel"}) {
            try (var recorder = InMemoryRecorder.factory(Set.of(), Set.of("final"), 8).get()) {
                var calls = new AtomicInteger();
                var spec = ObservationSpec.<String, String>of("terminal").onFinally((input, metadata) -> metadata.attribute(FINAL, calls.incrementAndGet()));
                Mono<String> result = Observations.observeMono(spec, mode, input -> switch (input) {
                    case "complete" -> Mono.just(input);
                    case "empty" -> Mono.empty();
                    case "error" -> Mono.error(new IllegalStateException("expected"));
                    default -> Mono.never();
                }).contextWrite(capture(recorder));
                for (int i = 1; i <= 2; i++) {
                    if (mode.equals("complete")) StepVerifier.create(result).expectNext(mode).verifyComplete();
                    else if (mode.equals("empty")) StepVerifier.create(result).verifyComplete();
                    else if (mode.equals("error")) StepVerifier.create(result).expectError(IllegalStateException.class).verify();
                    else StepVerifier.create(result).thenCancel().verify();
                    var last = recorder.snapshot().actions().get(i - 1);
                    assertEquals(i, calls.get()); assertEquals(i, last.attributes().get("final"));
                    assertEquals(mode.equals("cancel") ? InMemoryRecorder.Status.cancelled : mode.equals("error") ? InMemoryRecorder.Status.failed : InMemoryRecorder.Status.completed, last.status());
                }
            }
        }
    }

    @Test public void fluxFinalMetadataDoesNotCollectValuesAndSurvivesCancellation() {
        for (boolean cancel : new boolean[]{false, true}) try (var recorder = InMemoryRecorder.factory(Set.of(), Set.of("final"), 8).get()) {
            var seen = new AtomicInteger(); var finals = new AtomicInteger();
            var spec = ObservationSpec.<String, Integer>of("flux").onFinally((input, metadata) -> {
                finals.incrementAndGet(); metadata.attribute(FINAL, seen.get());
            });
            var source = Observations.observeFlux(spec, "input", ignored -> Flux.range(1, 4).doOnNext(value -> seen.incrementAndGet()))
                .contextWrite(capture(recorder));
            if (cancel) StepVerifier.create(source, 0).thenRequest(1).expectNext(1).thenCancel().verify();
            else StepVerifier.create(source).expectNext(1, 2, 3, 4).verifyComplete();
            assertEquals(1, finals.get()); assertEquals(cancel ? 1 : 4, recorder.snapshot().actions().get(0).attributes().get("final"));
        }
    }

    @Test public void finalExtractionIsOptionalAndItsFailureCannotChangeBusinessSignals() {
        var calls = new AtomicInteger();
        var spec = ObservationSpec.<String, String>of("optional").onFinally((input, metadata) -> {
            calls.incrementAndGet(); throw new IllegalStateException("observer failed");
        });
        assertEquals("ok", Observations.observeMono(spec, "input", ignored -> Mono.just("ok")).block()); assertEquals(0, calls.get());
        try (var recorder = InMemoryRecorder.factory(Set.of(), Set.of("final"), 8).get()) {
            assertEquals("ok", Observations.observeMono(spec, "input", ignored -> Mono.just("ok")).contextWrite(capture(recorder)).block());
            StepVerifier.create(Observations.observeMono(spec, "input", ignored -> Mono.<String>error(new UnsupportedOperationException()))
                .contextWrite(capture(recorder))).expectError(UnsupportedOperationException.class).verify();
            assertEquals(2, calls.get());
        }
    }
    @Test public void partialFluxFailurePublishesFinalMetadataBeforeTheError() {
        try (var recorder = InMemoryRecorder.factory(Set.of(), Set.of("final"), 8).get()) {
            var values = new AtomicInteger();
            var spec = ObservationSpec.<String, Integer>of("partial").onFinally((input, metadata) -> metadata.attribute(FINAL, values.get()));
            StepVerifier.create(Observations.observeFlux(spec, "input", ignored -> Flux.just(1, 2).doOnNext(value -> values.incrementAndGet())
                .concatWith(Mono.error(new IllegalStateException("failed after output")))).contextWrite(capture(recorder)))
                .expectNext(1, 2).expectError(IllegalStateException.class).verify();
            assertEquals(2, recorder.snapshot().actions().get(0).attributes().get("final"));
            assertEquals(InMemoryRecorder.Status.failed, recorder.snapshot().actions().get(0).status());
        }
    }
    @Test public void providerPresencePreservesDefaultAndExplicitDisabledPrecedence() {
        assertFalse(Observations.hasProvider(Context.empty()));
        var registration = Observations.registerDefaultProvider((action, context) -> RecorderSelection.disabled());
        try {
            assertTrue(Observations.hasProvider(Context.empty()));
            assertFalse(Observations.hasProvider(Context.of(RecorderProvider.class, RecorderProvider.disabled())));
            assertTrue(Observations.hasProvider(Context.of(RecorderProvider.class, (RecorderProvider) (action, context) -> RecorderSelection.disabled())));
        } finally { registration.dispose(); }
        assertFalse(Observations.hasProvider(Context.empty()));
    }
}
