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

public class ConditionalKeepOnlineSessionTest {

    @Test
    public void delegatesPublicationAndRemovalWithoutConvertingRejectionsOrErrors() {
        Session parent = new Session("device");
        ConditionalKeepOnlineSession wrapper = new ConditionalKeepOnlineSession(parent, Duration.ofMinutes(1));
        parent.result = Mono.just(false);
        StepVerifier.create(wrapper.publishConnection("node-a", 123)).expectNext(false).verifyComplete();
        assertEquals("node-a", parent.serverId);
        assertEquals(123, parent.time);
        parent.result = Mono.empty();
        StepVerifier.create(wrapper.unpublishConnection("node-b", 456)).verifyComplete();
        assertEquals("node-b", parent.serverId);
        assertEquals(456, parent.time);
        parent.result = Mono.error(new IllegalStateException("storage unavailable"));
        StepVerifier.create(wrapper.publishConnection("node-a", -1))
            .expectErrorMessage("storage unavailable").verify();
        StepVerifier.create(wrapper.unpublishConnection("node-a", 789))
            .expectErrorMessage("storage unavailable").verify();
    }

    @Test
    public void publicationUsesTheExplicitReplacementAtSubscriptionTime() {
        Session old = new Session("device"), current = new Session("device");
        ConditionalKeepOnlineSession wrapper = new ConditionalKeepOnlineSession(old, Duration.ofMinutes(1));
        Mono<Boolean> pending = wrapper.publishConnection("node-a", -1);
        wrapper.replaceWith(current);
        StepVerifier.create(pending).expectNext(true).verifyComplete();
        StepVerifier.create(wrapper.unpublishConnection("node-a", 123)).expectNext(true).verifyComplete();
        assertEquals(0, old.calls.get());
        assertEquals(2, current.calls.get());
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
            ConditionalKeepOnlineSession wrapper = new ConditionalKeepOnlineSession(parent, Duration.ofMinutes(1));
            wrapper.setIgnoreParent(true);
            byte[] bytes = KeepOnlineDeviceSessionProvider.INSTANCE.serialize(wrapper, registry).block();
            PersistentSession restored = KeepOnlineDeviceSessionProvider.INSTANCE.deserialize(bytes, registry).block();
            assertTrue(restored instanceof ConditionalKeepOnlineSession);
            assertTrue(((KeepOnlineSession) restored).isIgnoreParent());
            StepVerifier.create(((ConditionalDeviceSession) restored).publishConnection("node-a", -1))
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
        ConditionalKeepOnlineSession wrapper = new ConditionalKeepOnlineSession(parent, Duration.ofMinutes(1));
        DeviceSession ordinary = new LostDeviceSession("device", null, DefaultTransport.MQTT);
        assertThrows(IllegalArgumentException.class, () -> wrapper.replaceWith(ordinary));
        assertThrows(IllegalArgumentException.class, () -> wrapper.replaceWith(new Session("other-device")));
        assertThrows(IllegalArgumentException.class, () -> wrapper.replaceWith(null));
        assertSame(parent, wrapper.getParent());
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
