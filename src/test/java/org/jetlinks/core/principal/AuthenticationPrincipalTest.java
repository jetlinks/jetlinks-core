package org.jetlinks.core.principal;

import org.jetlinks.core.device.DeviceOperator;
import org.jetlinks.core.device.DevicePrincipal;
import org.jetlinks.core.device.DeviceRegistry;
import org.jetlinks.core.device.DeviceInfo;
import org.jetlinks.core.device.TestDeviceRegistry;
import org.jetlinks.core.device.TestProtocolSupport;
import org.jetlinks.core.device.StandaloneDeviceMessageBroker;
import org.junit.Test;
import reactor.core.publisher.Mono;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.*;

public class AuthenticationPrincipalTest {

    private final Identity identity = Identity.create("MQTT", "device-1");
    private final Credential credential = PasswordCredential.create("custom", "password".toCharArray());

    @Test
    public void existingFactoryAndImplementationsKeepProtocolFallback() {
        AuthenticationPrincipal old = AuthenticationPrincipal.create(identity, credential);
        assertFalse(old.isPlatformCredentialsOnly());
        AuthenticationPrincipal existing = new AuthenticationPrincipal() {
            public Identity identity() { return identity; }
            public Credential credential() { return credential; }
        };
        assertFalse(existing.isPlatformCredentialsOnly());
        assertFalse(AuthenticationPrincipal.isPlatformCredentialsOnly(Principal.create(identity, credential)));
    }

    @Test
    public void exclusiveConstraintSurvivesWrapperAccess() {
        AuthenticationPrincipal strict = AuthenticationPrincipal.create(identity, credential, true);
        Principal wrapper = new Principal() {
            public Identity identity() { return strict.identity(); }
            public Credential credential() { return strict.credential(); }
            public boolean isWrapperFor(Class<?> type) { return strict.isWrapperFor(type); }
            public <T> T unwrap(Class<T> type) { return strict.unwrap(type); }
        };
        assertTrue(AuthenticationPrincipal.isPlatformCredentialsOnly(wrapper));
        assertSame(identity, strict.identity());
        assertSame(credential, strict.credential());
        assertFalse(AuthenticationPrincipal.isPlatformCredentialsOnly(null));
    }

    @Test
    public void defaultRegistryDoesNotDowngradeAnExclusiveEntry() {
        AtomicInteger lookups = new AtomicInteger();
        DeviceRegistry registry = new TestDeviceRegistry(new TestProtocolSupport(), new StandaloneDeviceMessageBroker()) {
            @Override
            public Mono<DeviceOperator> getDevice(String id) {
                lookups.incrementAndGet();
                return super.getDevice(id);
            }
        };
        DeviceOperator device = registry.register(DeviceInfo.builder().id("device-1").build()).block();
        DevicePrincipal compatible = registry.resolveDevice(AuthenticationPrincipal.create(identity, credential)).block();
        assertFalse(compatible.isVerified());
        assertSame(device, compatible.getDevice());
        assertEquals(1, lookups.get());

        assertNull(registry.resolveDevice(AuthenticationPrincipal.create(identity, credential, true)).block());
        assertEquals(1, lookups.get());
    }
}
