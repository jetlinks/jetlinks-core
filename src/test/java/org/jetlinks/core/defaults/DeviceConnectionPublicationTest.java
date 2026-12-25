package org.jetlinks.core.defaults;

import org.jetlinks.core.Value;
import org.jetlinks.core.device.*;
import org.jetlinks.core.message.interceptor.DeviceMessageSenderInterceptor;
import org.junit.Test;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

/** 条件发布保护实际连接字段，而不是在方法外检查完版本后执行普通 online。 */
public class DeviceConnectionPublicationTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private DefaultDeviceOperator operator(TestConfigStorage storage) {
        TestProtocolSupport protocols = new TestProtocolSupport();
        StandaloneDeviceMessageBroker broker = new StandaloneDeviceMessageBroker();
        return new DefaultDeviceOperator("connection-test", protocols, id -> Mono.just(storage), broker,
            new TestDeviceRegistry(protocols, broker), DeviceMessageSenderInterceptor.DO_NOTING,
            device -> Mono.just(DeviceState.online));
    }

    @Test
    public void publishesTheWholeConnectionAndReturnsTheNewFact() {
        TestConfigStorage storage = new TestConfigStorage();
        DefaultDeviceOperator device = operator(storage);
        long connected = System.currentTimeMillis() - 1000;
        DeviceStateSnapshot result = device.compareAndSetOnline(0, "node-a", "session-a", "address-a", connected).block(TIMEOUT);
        assertNotNull(result); assertEquals(1, result.getRevision()); assertEquals(DeviceState.online, result.getState());
        assertEquals(Long.valueOf(connected), result.getValueSince());
        assertEquals("node-a", device.getConnectionServerId().block(TIMEOUT));
        assertEquals("session-a", device.getSessionId().block(TIMEOUT));
        assertEquals("address-a", device.getAddress().block(TIMEOUT));
        assertEquals(Long.valueOf(connected), device.getOnlineTime().block(TIMEOUT));
        assertEquals(result.getRevision(), device.getStateSnapshot().block(TIMEOUT).getRevision());
        assertFalse(storage.getConfig(DefaultDeviceOperator.STATE_SNAPSHOT).block(TIMEOUT).asString().contains("session-a"));
    }

    @Test
    public void anOldRegistrationCannotReplaceANewerNodeOrItsConnectionFields() {
        DefaultDeviceOperator device = operator(new TestConfigStorage());
        long oldRevision = device.getStateSnapshot().block(TIMEOUT).getRevision();
        device.online("node-b", "session-b", "address-b").block(TIMEOUT);
        DeviceStateSnapshot current = device.getStateSnapshot().block(TIMEOUT);
        Long onlineTime = device.getOnlineTime().block(TIMEOUT);
        assertNull(device.compareAndSetOnline(oldRevision, "node-a", "session-a", "address-a", 10).block(TIMEOUT));
        assertEquals("node-b", device.getConnectionServerId().block(TIMEOUT));
        assertEquals("session-b", device.getSessionId().block(TIMEOUT));
        assertEquals("address-b", device.getAddress().block(TIMEOUT));
        assertEquals(onlineTime, device.getOnlineTime().block(TIMEOUT));
        assertEquals(current.getRevision(), device.getStateSnapshot().block(TIMEOUT).getRevision());
    }

    @Test
    public void aConcurrentCasLossCannotBeRetriedAsAnUnconditionalOnline() {
        AtomicBoolean holdNext = new AtomicBoolean();
        AtomicInteger staleWrites = new AtomicInteger();
        Sinks.Empty<Void> captured = Sinks.empty(), release = Sinks.empty();
        TestConfigStorage storage = new TestConfigStorage() {
            @Override
            public Mono<Boolean> compareAndSet(String key, Object expected, Map<String, Object> updates) {
                if ("node-a".equals(updates.get(DeviceConfigKey.connectionServerId.getKey()))) staleWrites.incrementAndGet();
                if (holdNext.compareAndSet(true, false)) {
                    captured.tryEmitEmpty();
                    return release.asMono().then(Mono.defer(() -> super.compareAndSet(key, expected, updates)));
                }
                return super.compareAndSet(key, expected, updates);
            }
        };
        DefaultDeviceOperator device = operator(storage);
        device.online("original", "original-session", "original-address").block(TIMEOUT);
        long revision = device.getStateSnapshot().block(TIMEOUT).getRevision();
        holdNext.set(true);
        StepVerifier.create(device.compareAndSetOnline(revision, "node-a", "session-a", "address-a", 10))
            .then(() -> {
                captured.asMono().block(TIMEOUT);
                assertNotNull(device.compareAndSetOnline(revision, "node-b", "session-b", "address-b", 20).block(TIMEOUT));
                release.tryEmitEmpty();
            })
            .verifyComplete();
        assertEquals(1, staleWrites.get());
        assertEquals("node-b", device.getConnectionServerId().block(TIMEOUT));
        assertEquals("session-b", device.getSessionId().block(TIMEOUT));
        assertEquals("address-b", device.getAddress().block(TIMEOUT));
        assertEquals(Long.valueOf(20), device.getOnlineTime().block(TIMEOUT));
        assertEquals(revision + 1, device.getStateSnapshot().block(TIMEOUT).getRevision());
    }

    @Test
    public void optionalMirrorsAndContinuousSinceFollowTheExistingOnlineRules() {
        DefaultDeviceOperator device = operator(new TestConfigStorage());
        long connected = System.currentTimeMillis() - 1000;
        DeviceStateSnapshot first = device.compareAndSetOnline(0, "a", "first", "original", connected).block(TIMEOUT);
        DeviceStateSnapshot next = device.compareAndSetOnline(first.getRevision(), "a", "second", null, -1).block(TIMEOUT);
        assertEquals(first.getValueSince(), next.getValueSince());
        assertEquals("second", device.getSessionId().block(TIMEOUT));
        assertEquals("original", device.getAddress().block(TIMEOUT));
        assertEquals(Long.valueOf(connected), device.getOnlineTime().block(TIMEOUT));
    }

    @Test
    public void unsupportedStorageDoesNotFallBackToWritingTheRoute() {
        AtomicInteger writes = new AtomicInteger();
        TestConfigStorage storage = new TestConfigStorage() {
            @Override public boolean supportsAtomicUpdates() { return false; }
            @Override public Mono<Boolean> setConfigs(Map<String, Object> values) { writes.incrementAndGet(); return super.setConfigs(values); }
            @Override public Mono<Boolean> compareAndSet(String key, Object expected, Map<String, Object> updates) {
                writes.incrementAndGet(); return super.compareAndSet(key, expected, updates);
            }
        };
        DefaultDeviceOperator device = operator(storage);
        StepVerifier.create(device.compareAndSetOnline(0, "a", "session", null, -1))
            .expectError(UnsupportedOperationException.class).verify();
        assertEquals(0, writes.get()); assertNull(device.getConnectionServerId().block(TIMEOUT));
    }

    @Test
    public void invalidParametersCannotWritePartialConnectionInformation() {
        DefaultDeviceOperator device = operator(new TestConfigStorage());
        for (Mono<DeviceStateSnapshot> invalid : java.util.List.of(
            device.compareAndSetOnline(-1, "a", "session", null, -1),
            device.compareAndSetOnline(0, " ", "session", null, -1),
            device.compareAndSetOnline(0, "a", " ", null, -1))) {
            StepVerifier.create(invalid).expectError(IllegalArgumentException.class).verify();
        }
        assertNull(device.getConnectionServerId().block(TIMEOUT)); assertEquals(0, device.getStateSnapshot().block(TIMEOUT).getRevision());
    }

    @Test
    public void storageErrorsPropagateWithoutPublishingAnyConnectionFields() {
        TestConfigStorage storage = new TestConfigStorage() {
            @Override public Mono<Boolean> compareAndSet(String key, Object expected, Map<String, Object> updates) {
                return Mono.error(new IllegalStateException("storage unavailable"));
            }
        };
        DefaultDeviceOperator device = operator(storage);
        StepVerifier.create(device.compareAndSetOnline(0, "a", "session", null, -1))
            .expectErrorMessage("storage unavailable").verify();
        assertNull(device.getConnectionServerId().block(TIMEOUT));
        assertNull(storage.getConfig(DefaultDeviceOperator.STATE_SNAPSHOT).block(TIMEOUT));
    }

    @Test
    public void blockingWrapperPreservesTheReactiveResultAndConditionalArguments() {
        Mono<DeviceStateSnapshot> result = Mono.empty();
        DeviceOperator target = (DeviceOperator) Proxy.newProxyInstance(DeviceOperator.class.getClassLoader(), new Class<?>[]{DeviceOperator.class},
            (proxy, method, args) -> {
                assertEquals("compareAndSetOnline", method.getName());
                assertArrayEquals(new Object[]{42L, "node", "session", "address", 100L}, args);
                return result;
            });
        BlockingDeviceOperator blocking = new BlockingDeviceOperator(target, Duration.ofSeconds(2), reactor.util.context.Context.empty());
        assertSame(result, blocking.compareAndSetOnline(42, "node", "session", "address", 100));
    }
}
