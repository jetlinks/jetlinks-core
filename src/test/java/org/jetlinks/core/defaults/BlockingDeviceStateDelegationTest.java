package org.jetlinks.core.defaults;
import org.jetlinks.core.device.*;
import org.junit.Test;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;
public class BlockingDeviceStateDelegationTest {
 @Test public void forwardsConditionalSignalsAndArguments() {
  Mono<DeviceStateSnapshot> result=Mono.empty();AtomicReference<Object[]> arguments=new AtomicReference<>();
  DeviceOperator target=(DeviceOperator)Proxy.newProxyInstance(DeviceOperator.class.getClassLoader(),new Class<?>[]{DeviceOperator.class},(proxy,method,args)->{arguments.set(args);assertEquals("compareAndSetState",method.getName());return result;});
  BlockingDeviceOperator blocking=new BlockingDeviceOperator(target,Duration.ofSeconds(2),Context.empty());
  assertSame(result,blocking.compareAndSetState(42,DeviceState.offline,100L));
  assertArrayEquals(new Object[]{42L,DeviceState.offline,100L},arguments.get());
 }
}
