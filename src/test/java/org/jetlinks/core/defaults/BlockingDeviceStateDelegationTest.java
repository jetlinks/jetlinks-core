package org.jetlinks.core.defaults;

import org.jetlinks.core.device.DeviceOperator;
import org.jetlinks.core.device.DeviceState;
import org.jetlinks.core.device.DeviceStateSnapshot;
import org.junit.Test;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class BlockingDeviceStateDelegationTest {
    @Test
    public void delegatesOwnerAndAdmissionSignalsWithoutReReadingState() {
        DeviceStateSnapshot owner = new DeviceStateSnapshot(DeviceState.online, 10L, 20, 3, "node", "session", 10);
        Mono<DeviceStateSnapshot> claimed = Mono.just(owner);
        Mono<Boolean> rejected = Mono.just(false);
        Mono<Boolean> empty = Mono.empty();
        AtomicReference<Object[]> arguments = new AtomicReference<>();
        DeviceOperator target = (DeviceOperator) Proxy.newProxyInstance(
            DeviceOperator.class.getClassLoader(), new Class<?>[]{DeviceOperator.class}, (proxy, method, args) -> {
                arguments.set(args);
                switch (method.getName()) {
                    case "claimSession":
                        return claimed;
                    case "confirmSession":
                        return rejected;
                    case "offline":
                        return empty;
                    default:
                        throw new AssertionError("Unexpected delegate call: " + method.getName());
                }
            });
        BlockingDeviceOperator blocking = new BlockingDeviceOperator(target, Duration.ofSeconds(2), Context.empty());
        assertSame(claimed, blocking.claimSession("node", "session", "address", 10, 11, owner));
        assertArrayEquals(new Object[]{"node", "session", "address", 10L, 11L, owner}, arguments.get());
        assertSame(rejected, blocking.confirmSession(owner));
        assertSame(owner, arguments.get()[0]);
        assertSame(empty, blocking.offline(owner));
        assertSame(owner, arguments.get()[0]);
    }
}
