package org.jetlinks.core.server.session;

import org.jetlinks.core.device.DeviceOperator;
import org.jetlinks.core.device.DeviceRegistry;
import org.jetlinks.core.message.codec.DefaultTransport;
import org.junit.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class KeepOnlineConditionalSessionTest {

    @Test
    public void delegatesPublicationAndRemovalWithoutConvertingRejectionsOrErrors() {
        Session parent = new Session("device");
        KeepOnlineSession wrapper = new KeepOnlineSession(parent, Duration.ofMinutes(1));
        ConditionalDeviceSession publisher = ConditionalDeviceSession.unwrap(wrapper);
        assertSame(parent, publisher);
        parent.result = Mono.just(false);
        StepVerifier.create(publisher.publishConnection("node-a", 123)).expectNext(false).verifyComplete();
        assertEquals("node-a", parent.serverId);
        assertEquals(123, parent.time);
        parent.result = Mono.empty();
        StepVerifier.create(publisher.unpublishConnection("node-b", 456)).verifyComplete();
        assertEquals("node-b", parent.serverId);
        assertEquals(456, parent.time);
        parent.result = Mono.error(new IllegalStateException("storage unavailable"));
        StepVerifier.create(publisher.publishConnection("node-a", -1))
            .expectErrorMessage("storage unavailable").verify();
        StepVerifier.create(publisher.unpublishConnection("node-a", 789))
            .expectErrorMessage("storage unavailable").verify();
    }

    @Test
    public void replacementPreservesTheConnectionIdentityAndCapturedPublisher() {
        Session old = new Session("device"), current = new Session("device");
        KeepOnlineSession wrapper = new KeepOnlineSession(old, Duration.ofMinutes(1));
        ConditionalDeviceSession publisher = ConditionalDeviceSession.unwrap(wrapper);
        Mono<Boolean> pending = Mono.defer(() -> publisher.publishConnection("node-a", -1));
        wrapper.replaceWith(current);
        StepVerifier.create(pending).expectNext(true).verifyComplete();
        StepVerifier.create(publisher.unpublishConnection("node-a", 123)).expectNext(true).verifyComplete();
        assertEquals(2, old.calls.get());
        assertEquals(0, current.calls.get());
        assertSame(current, wrapper.getParent());
    }

    @Test
    public void persistedWrapperPreservesTheExplicitCapabilityOnlyWhenTheParentIsRestored() {
        String providerId = "conditional-keep-online-test";
        DeviceOperator device = (DeviceOperator) Proxy.newProxyInstance(DeviceOperator.class.getClassLoader(),
            new Class<?>[]{DeviceOperator.class}, (proxy, method, args) -> {
                if (method.getName().equals("getDeviceId")) return "device";
                throw new UnsupportedOperationException(method.getName());
            });
        DeviceRegistry registry = (DeviceRegistry) Proxy.newProxyInstance(DeviceRegistry.class.getClassLoader(),
            new Class<?>[]{DeviceRegistry.class}, (proxy, method, args) -> {
                if (method.getName().equals("getDevice")) return Mono.just(device);
                throw new UnsupportedOperationException(method.getName());
            });
        Session parent = new Session("device") {
            @Override public DeviceOperator getOperator() { return device; }
        };
        DeviceSessionProvider provider = new DeviceSessionProvider() {
            @Override public String getId() { return providerId; }
            @Override public Mono<PersistentSession> deserialize(byte[] data, DeviceRegistry ignored) { return Mono.just(parent); }
            @Override public Mono<byte[]> serialize(PersistentSession session, DeviceRegistry ignored) { return Mono.just(new byte[]{1}); }
        };
        DeviceSessionProviders.register(provider);
        try {
            KeepOnlineSession wrapper = new KeepOnlineSession(parent, Duration.ofMinutes(1));
            wrapper.setIgnoreParent(true);
            byte[] bytes = KeepOnlineDeviceSessionProvider.INSTANCE.serialize(wrapper, registry).block();
            PersistentSession restored = KeepOnlineDeviceSessionProvider.INSTANCE.deserialize(bytes, registry).block();
            assertTrue(restored instanceof KeepOnlineSession);
            assertTrue(((KeepOnlineSession) restored).isIgnoreParent());
            StepVerifier.create(ConditionalDeviceSession.unwrap(restored).publishConnection("node-a", -1))
                .expectNext(true).verifyComplete();
            assertEquals(1, parent.calls.get());

            DeviceSessionProviders.providers.remove(providerId, provider);
            StepVerifier.create(KeepOnlineDeviceSessionProvider.INSTANCE.deserialize(bytes, registry))
                .verifyComplete();
        } finally {
            DeviceSessionProviders.providers.remove(providerId, provider);
        }
    }

    @Test
    public void replacementCannotLoseTheCapabilityOrSwitchDeviceIdentity() {
        Session parent = new Session("device");
        KeepOnlineSession wrapper = new KeepOnlineSession(parent, Duration.ofMinutes(1));
        DeviceSession ordinary = new LostDeviceSession("device", null, DefaultTransport.MQTT);
        assertThrows(IllegalArgumentException.class, () -> wrapper.replaceWith(ordinary));
        assertThrows(IllegalArgumentException.class, () -> wrapper.replaceWith(new Session("other-device")));
        Session nextGeneration = new Session("device") {
            @Override public String getId() { return "next-generation"; }
        };
        assertThrows(IllegalArgumentException.class, () -> wrapper.replaceWith(nextGeneration));
        assertThrows(IllegalArgumentException.class, () -> wrapper.replaceWith(null));
        assertThrows(IllegalArgumentException.class, () -> wrapper.replaceWith(wrapper));
        assertSame(parent, wrapper.getParent());
    }

    @Test
    public void resolverChecksNestedWrappersAndRejectsSameDeviceWrongGeneration() {
        Session parent = new Session("device");
        KeepOnlineSession nested = new KeepOnlineSession(new KeepOnlineSession(parent, Duration.ZERO), Duration.ZERO);
        assertSame(parent, ConditionalDeviceSession.unwrap(nested));
        KeepOnlineSession invalid = new KeepOnlineSession(parent, Duration.ZERO) {
            @Override public String getId() { return "wrong-generation"; }
        };
        assertThrows(IllegalStateException.class, () -> ConditionalDeviceSession.unwrap(invalid));
        DeviceSession child = new ChildrenDeviceSession("child", parent, null);
        assertTrue(child.isWrapFrom(ConditionalDeviceSession.class));
        assertNull(ConditionalDeviceSession.unwrap(child));
        assertNull(ConditionalDeviceSession.unwrap(new KeepOnlineSession(child, Duration.ZERO)));
    }

    @Test
    public void ordinaryKeepOnlineReplacementRemainsAvailable() {
        DeviceSession first = new LostDeviceSession("ordinary", null, DefaultTransport.TCP);
        DeviceSession next = new LostDeviceSession("ordinary", null, DefaultTransport.TCP);
        KeepOnlineSession wrapper = new KeepOnlineSession(first, Duration.ZERO);
        wrapper.replaceWith(next);
        assertSame(next, wrapper.getParent());
        assertNull(ConditionalDeviceSession.unwrap(wrapper));
    }

    private static class Session extends LostDeviceSession implements ConditionalDeviceSession, PersistentSession {
        final AtomicInteger calls = new AtomicInteger();
        Mono<Boolean> result = Mono.just(true);
        String serverId;
        long time;

        Session(String deviceId) {
            super(deviceId, null, DefaultTransport.MQTT);
        }

        @Override public String getProvider() { return "conditional-keep-online-test"; }

        @Override
        public Mono<Boolean> publishConnection(String serverId, long onlineTime) {
            calls.incrementAndGet();
            this.serverId = serverId;
            time = onlineTime;
            return result;
        }

        @Override
        public Mono<Boolean> unpublishConnection(String serverId, long offlineTime) {
            calls.incrementAndGet();
            this.serverId = serverId;
            time = offlineTime;
            return result;
        }
    }
}
