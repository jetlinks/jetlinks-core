package org.jetlinks.core.cache;

import org.junit.Test;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class UnicastFileQueueTest {

    @Test
    public void drainBeforeCompletingOrFailing() {
        for (boolean fail : new boolean[]{false, true}) {
            TestQueue queue = new TestQueue();
            Sinks.Many<Integer> sink = new UnicastFileQueue<>(queue, true).sink;
            IllegalStateException error = new IllegalStateException();
            var verifier = StepVerifier.create(sink.asFlux(), 0)
                .then(() -> assertEquals(Sinks.EmitResult.OK, sink.tryEmitNext(1)))
                .then(() -> assertEquals(Sinks.EmitResult.OK, sink.tryEmitNext(2)))
                .then(() -> assertEquals(Sinks.EmitResult.OK, fail ? sink.tryEmitError(error) : sink.tryEmitComplete()))
                .thenRequest(1)
                .expectNext(1)
                .then(() -> assertEquals(0, queue.closes))
                .thenRequest(1)
                .expectNext(2);
            if (fail) {
                verifier.expectErrorMatches(e -> e == error).verify();
            } else {
                verifier.verifyComplete();
            }
            assertEquals(1, queue.closes);
            assertTrue(queue.isEmpty());
        }
    }

    @Test
    public void cancelWithDiscardAfterCompletionKeepsOnlyPendingRecords() {
        TestQueue queue = new TestQueue();
        Sinks.Many<Integer> sink = new UnicastFileQueue<>(queue, false).sink;
        List<Integer> discarded = new ArrayList<>();
        StepVerifier.create(sink.asFlux().doOnDiscard(Integer.class, discarded::add), 0)
            .then(() -> assertEquals(Sinks.EmitResult.OK, sink.tryEmitNext(1)))
            .then(() -> assertEquals(Sinks.EmitResult.OK, sink.tryEmitNext(2)))
            .then(() -> assertEquals(Sinks.EmitResult.OK, sink.tryEmitComplete()))
            .thenRequest(1)
            .expectNext(1)
            .thenCancel()
            .verify();
        assertTrue(discarded.isEmpty());
        assertEquals(List.of(2), new ArrayList<>(queue));
        assertEquals(1, queue.closes);
    }

    @Test
    public void emptyTerminationClosesEvenWithoutSubscriber() {
        TestQueue queue = new TestQueue();
        Sinks.Many<Integer> sink = new UnicastFileQueue<>(queue, false).sink;
        assertEquals(Sinks.EmitResult.OK, sink.tryEmitComplete());
        assertEquals(1, queue.closes);
        StepVerifier.create(sink.asFlux()).verifyComplete();
        assertEquals(1, queue.closes);
    }

    private static final class TestQueue extends ArrayDeque<Integer> implements FileQueue<Integer> {
        int closes;

        @Override
        public Integer poll() {
            assertEquals(0, closes);
            return super.poll();
        }

        @Override
        public void close() {
            closes++;
        }

        @Override
        public void flush() {
        }
    }
}
