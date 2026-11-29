package org.jetlinks.core.utils;

import org.jetlinks.core.message.DeviceMessage;
import org.jetlinks.core.message.interceptor.SerialDeviceMessageSenderInterceptor;
import org.jetlinks.core.message.property.ReadPropertyMessage;
import org.junit.Test;
import org.reactivestreams.Subscription;
import reactor.core.CoreSubscriber;
import reactor.core.Disposable;
import reactor.core.Exceptions;
import reactor.core.publisher.Mono;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class SerialFluxCancellationFailureTest {
    @Test
    public void activeCancellationFailureEndsWaitersAndRejectsNewWork() {
        SerialFlux<Integer> serial = new SerialFlux<>();
        IllegalStateException failure = new IllegalStateException("native cancel failed");
        AtomicInteger calls = new AtomicInteger();
        Disposable active = serial.join(Mono.<Integer>create(sink -> sink.onCancel(() -> { throw failure; }))).subscribe();
        CompletableFuture<Integer> first = serial.join(Mono.fromSupplier(calls::incrementAndGet)).toFuture();
        CompletableFuture<Integer> second = serial.join(Mono.fromSupplier(calls::incrementAndGet)).toFuture();
        try {
            assertSame(failure, failure(active::dispose));
            assertSame(failure, error(first));
            assertSame(failure, error(second));
            assertTrue(serial.isDisposed());
            assertTrue(error(serial.join(Mono.fromSupplier(calls::incrementAndGet)).toFuture()) instanceof CancellationException);
            assertEquals(0, calls.get());
            assertEquals(0, serial.size());
        } finally { serial.dispose(); }
    }

    @Test
    public void disposalFailureEndsAllWaitersAndCanBeRepeated() {
        SerialFlux<Integer> serial = new SerialFlux<>();
        IllegalStateException failure = new IllegalStateException("native cancel failed");
        AtomicInteger cancellations = new AtomicInteger(), calls = new AtomicInteger();
        CompletableFuture<Integer> active = serial.join(Mono.<Integer>create(sink -> sink.onCancel(() -> {
            cancellations.incrementAndGet();
            throw failure;
        }))).toFuture();
        CompletableFuture<Integer> first = serial.join(Mono.fromSupplier(calls::incrementAndGet)).toFuture();
        CompletableFuture<Integer> second = serial.join(Mono.fromSupplier(calls::incrementAndGet)).toFuture();
        try {
            assertSame(failure, failure(serial::dispose));
            assertTrue(error(active) instanceof CancellationException);
            assertTrue(error(first) instanceof CancellationException);
            assertTrue(error(second) instanceof CancellationException);
            serial.dispose();
            assertEquals(1, cancellations.get());
            assertEquals(0, calls.get());
            assertEquals(0, serial.size());
        } finally { serial.dispose(); }
    }

    @Test
    public void disposalAggregatesNativeAndNotificationFailures() {
        assertAggregatedFailures(false);
    }

    @Test
    public void cancellationAggregatesNativeAndNotificationFailures() {
        assertAggregatedFailures(true);
    }

    private static void assertAggregatedFailures(boolean cancelActive) {
        SerialFlux<Integer> serial = new SerialFlux<>();
        IllegalStateException nativeFailure = new IllegalStateException("native cancel failed");
        IllegalArgumentException first = new IllegalArgumentException("first notification failed");
        IllegalArgumentException second = new IllegalArgumentException("second notification failed");
        Disposable active = serial.join(Mono.<Integer>create(sink -> sink.onCancel(() -> { throw nativeFailure; })))
            .subscribe(ignore -> fail(), ignore -> {});
        serial.join(Mono.just(1)).subscribe(throwingSubscriber(first));
        serial.join(Mono.just(2)).subscribe(throwingSubscriber(second));
        CompletableFuture<Integer> healthy = serial.join(Mono.just(3)).toFuture();
        try {
            RuntimeException failure = failure(cancelActive ? active::dispose : serial::dispose);
            assertEquals(List.of(nativeFailure, first, second), Exceptions.unwrapMultiple(failure));
            if (cancelActive) assertSame(nativeFailure, error(healthy));
            else assertTrue(error(healthy) instanceof CancellationException);
            assertTrue(serial.isDisposed());
            assertEquals(0, serial.size());
        } finally { serial.dispose(); }
    }

    @Test
    public void reentrantCancellationWorkFailsWithoutRunning() {
        SerialFlux<Integer> serial = new SerialFlux<>();
        IllegalStateException failure = new IllegalStateException("native cancel failed");
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<CompletableFuture<Integer>> reentrant = new AtomicReference<>();
        Disposable active = serial.join(Mono.<Integer>create(sink -> sink.onCancel(() -> {
            reentrant.set(serial.join(Mono.fromSupplier(calls::incrementAndGet)).toFuture());
            throw failure;
        }))).subscribe();
        try {
            assertSame(failure, failure(active::dispose));
            assertSame(failure, error(reentrant.get()));
            assertEquals(0, calls.get());
            assertEquals(0, serial.size());
        } finally { serial.dispose(); }
    }

    @Test
    public void concurrentWorkCannotStartWhileCancellationIsUnconfirmed() throws Exception {
        SerialFlux<Integer> serial = new SerialFlux<>();
        IllegalStateException failure = new IllegalStateException("native cancel failed");
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        AtomicReference<Throwable> observed = new AtomicReference<>();
        Disposable active = serial.join(Mono.<Integer>create(sink -> sink.onCancel(() -> {
            entered.countDown();
            await(release);
            throw failure;
        }))).subscribe();
        CompletableFuture<Integer> first = serial.join(Mono.fromSupplier(calls::incrementAndGet)).toFuture();
        Thread cancelling = new Thread(() -> { try { active.dispose(); } catch (Throwable error) { observed.set(error); } });
        cancelling.start();
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            CompletableFuture<Integer> second = serial.join(Mono.fromSupplier(calls::incrementAndGet)).toFuture();
            assertEquals(0, calls.get());
            release.countDown();
            cancelling.join(5000);
            assertFalse(cancelling.isAlive());
            assertSame(failure, observed.get());
            assertSame(failure, error(first));
            assertSame(failure, error(second));
            assertEquals(0, calls.get());
        } finally { release.countDown(); cancelling.join(5000); serial.dispose(); }
    }

    @Test
    public void deviceMessageCancellationFailureEndsFollowingCommands() {
        SerialDeviceMessageSenderInterceptor interceptor = new SerialDeviceMessageSenderInterceptor();
        ReadPropertyMessage first = new ReadPropertyMessage(), second = new ReadPropertyMessage();
        first.setDeviceId("review-device");
        second.setDeviceId("review-device");
        IllegalStateException failure = new IllegalStateException("sender cancel failed");
        AtomicInteger calls = new AtomicInteger();
        Disposable active = interceptor.doSend(null, first, Mono.<DeviceMessage>create(sink -> sink.onCancel(() -> {
            throw failure;
        })).flux()).subscribe();
        CompletableFuture<?> queued = interceptor.doSend(null, second, Mono.<DeviceMessage>fromSupplier(() -> {
            calls.incrementAndGet();
            return second;
        }).flux()).collectList().toFuture();
        try {
            assertSame(failure, failure(active::dispose));
            assertSame(failure, error(queued));
            assertTrue(error(interceptor.doSend(null, second, Mono.<DeviceMessage>just(second).flux())
                .collectList().toFuture()) instanceof CancellationException);
            assertEquals(0, calls.get());
        } finally { queued.cancel(false); }
    }

    private static CoreSubscriber<Integer> throwingSubscriber(RuntimeException failure) {
        return new CoreSubscriber<>() {
            @Override public void onSubscribe(Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            @Override public void onNext(Integer value) { fail("Queued source must not run"); }
            @Override public void onComplete() { fail("Expected a terminal error"); }
            @Override public void onError(Throwable error) { throw failure; }
        };
    }

    private static Throwable error(CompletableFuture<?> future) {
        assertTrue("Accepted work must terminate", future.isDone());
        Throwable failure = future.handle((value, error) -> error).join();
        assertNotNull(failure);
        return failure;
    }

    private static RuntimeException failure(Runnable action) {
        try { action.run(); fail("Expected cancellation failure"); return null; }
        catch (RuntimeException failure) { return failure; }
    }

    private static void await(CountDownLatch latch) {
        try { assertTrue(latch.await(5, TimeUnit.SECONDS)); }
        catch (InterruptedException error) { Thread.currentThread().interrupt(); throw new AssertionError(error); }
    }
}
