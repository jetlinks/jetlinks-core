package org.jetlinks.core.cache;

import org.junit.Test;
import org.reactivestreams.Subscription;
import reactor.core.publisher.BaseSubscriber;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class UnicastFileQueueTest {

    @Test
    public void drainBeforeCompletingOrFailing() {
        checkDrain(false);
    }

    @Test
    public void closeFailurePreservesLastItemAndOriginalTerminalSignal() {
        checkDrain(true);
    }

    private void checkDrain(boolean failClose) {
        for (boolean fail : new boolean[]{false, true}) {
            TestQueue queue = new TestQueue();
            queue.failClose = failClose;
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
    public void cancelDuringPollDiscardsOnlyTheInFlightItem() {
        List<Integer> delivered = new ArrayList<>();
        List<Integer> discarded = new ArrayList<>();
        var subscriber = new BaseSubscriber<Integer>() {
            @Override
            protected void hookOnSubscribe(Subscription subscription) {
                // Request after both records have been queued.
            }

            @Override
            protected void hookOnNext(Integer value) {
                delivered.add(value);
            }
        };
        TestQueue queue = new TestQueue();
        var buffer = new FileQueueProxy<Integer>(queue) {
            @Override
            public Integer poll() {
                Integer value = super.poll();
                subscriber.cancel();
                return value;
            }
        };
        var sink = new UnicastFileQueue<>(buffer, false).sink;
        sink.asFlux().doOnDiscard(Integer.class, discarded::add).subscribe(subscriber);
        assertEquals(Sinks.EmitResult.OK, sink.tryEmitNext(1));
        assertEquals(Sinks.EmitResult.OK, sink.tryEmitNext(2));
        subscriber.request(1);
        assertTrue(delivered.isEmpty());
        assertEquals(List.of(1), discarded);
        assertEquals(List.of(2), new ArrayList<>(queue));
        assertEquals(1, queue.closes);
    }

    @Test
    public void closeFailureOnEmptyQueueDoesNotInterruptCompletion() {
        TestQueue queue = new TestQueue();
        queue.failClose = true;
        Sinks.Many<Integer> sink = new UnicastFileQueue<>(queue, false).sink;
        StepVerifier.create(sink.asFlux())
            .then(() -> assertEquals(Sinks.EmitResult.OK, sink.tryEmitComplete()))
            .verifyComplete();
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
        boolean failClose;

        @Override
        public Integer poll() {
            assertEquals(0, closes);
            return super.poll();
        }

        @Override
        public void close() {
            closes++;
            if (failClose) {
                throw new IllegalStateException("close failed");
            }
        }

        @Override
        public void flush() {
        }
    }
}
