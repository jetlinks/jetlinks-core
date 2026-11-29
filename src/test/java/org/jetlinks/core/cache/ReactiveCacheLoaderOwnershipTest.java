package org.jetlinks.core.cache;

import org.junit.Test;
import reactor.core.Disposable;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import reactor.test.publisher.TestPublisher;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** The cache owns emitted results, not Disposable intermediates in a loader's upstream chain. */
public class ReactiveCacheLoaderOwnershipTest {
    @Test
    public void ignoredBorrowedPoolIsNotDisposedWhileLoadingItsOwner() {
        ReactiveCacheContainer<String, Resource> cache = ReactiveCacheContainer.create();
        Resource pool = new Resource(), result = new Resource();
        cache.computeIfAbsent("entry", key -> Mono.just(pool).thenReturn(result))
            .as(StepVerifier::create).expectNext(result).verifyComplete();
        assertEquals(0, pool.disposals.get());
        assertEquals(0, result.disposals.get());
        cache.remove("entry");
        assertEquals(1, result.disposals.get());
        assertEquals(0, pool.disposals.get());
    }

    @Test
    public void filteringBorrowedResourcesOnFailedReloadPreservesBothOwners() {
        ReactiveCacheContainer<String, Resource> cache = ReactiveCacheContainer.create();
        Resource pool = new Resource(), original = new Resource();
        cache.put("entry", original);
        cache.compute("entry", (key, old) -> Mono.just(pool).filter(value -> false)
            .then(Mono.error(new IllegalStateException("reload failed"))))
            .as(StepVerifier::create).expectErrorMessage("reload failed").verify();
        assertSame(original, cache.getNow("entry"));
        assertEquals(0, pool.disposals.get());
        assertEquals(0, original.disposals.get());
        cache.dispose();
        assertEquals(1, original.disposals.get());
    }

    @Test
    public void nestedLoadsDoNotDisposeAnotherCachesResult() {
        ReactiveCacheContainer<String, Resource> inner = ReactiveCacheContainer.create();
        ReactiveCacheContainer<String, Resource> outer = ReactiveCacheContainer.create();
        Resource pool = new Resource(), innerResult = new Resource(), outerResult = new Resource();
        outer.computeIfAbsent("outer", key -> inner.computeIfAbsent("inner", ignored ->
            Mono.just(pool).thenReturn(innerResult)).filter(value -> false).thenReturn(outerResult))
            .as(StepVerifier::create).expectNext(outerResult).verifyComplete();
        assertEquals(0, pool.disposals.get());
        assertEquals(0, innerResult.disposals.get());
        assertEquals(0, outerResult.disposals.get());
        inner.dispose(); outer.dispose();
        assertEquals(1, innerResult.disposals.get());
        assertEquals(1, outerResult.disposals.get());
        assertEquals(0, pool.disposals.get());
    }

    @Test
    public void deliveredLateResultIsReleasedWithoutReplacingNewEntry() {
        ReactiveCacheContainer<String, Resource> cache = ReactiveCacheContainer.create();
        TestPublisher<Resource> source = TestPublisher.createNoncompliant(TestPublisher.Violation.DEFER_CANCELLATION);
        cache.computeIfAbsent("entry", key -> source.mono()).subscribe();
        cache.take("entry");
        Resource replacement = new Resource(), late = new Resource();
        cache.put("entry", replacement);
        source.next(late).complete();
        assertSame(replacement, cache.getNow("entry"));
        assertEquals(1, late.disposals.get());
        assertEquals(0, replacement.disposals.get());
        cache.dispose();
        assertEquals(1, replacement.disposals.get());
    }

    private static final class Resource implements Disposable {
        private final AtomicInteger disposals = new AtomicInteger();
        @Override public void dispose() { disposals.incrementAndGet(); }
    }
}
