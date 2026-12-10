package org.jetlinks.core.defaults;

import org.jetlinks.core.device.*;
import org.jetlinks.core.Value;
import org.jetlinks.core.message.interceptor.DeviceMessageSenderInterceptor;
import org.junit.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import java.util.*;
import static org.junit.Assert.*;

public class DeviceStateSnapshotTest {
    private DefaultDeviceOperator operator(TestConfigStorage storage) {
        TestProtocolSupport protocols = new TestProtocolSupport();
        StandaloneDeviceMessageBroker broker = new StandaloneDeviceMessageBroker();
        return new DefaultDeviceOperator("state-test", protocols, id -> Mono.just(storage), broker,
            new TestDeviceRegistry(protocols, broker), DeviceMessageSenderInterceptor.DO_NOTING,
            device -> Mono.just(DeviceState.online));
    }
    @Test public void readingLegacyStatesNeverWritesOrInventsSince() {
        for (byte state : new byte[]{DeviceState.online, DeviceState.offline, DeviceState.noActive}) {
            TestConfigStorage storage = new TestConfigStorage();
            storage.setConfig("state", state).block();
            storage.setConfig("onlineTime", 1L).block();
            DefaultDeviceOperator device = operator(storage);
            assertEquals(state, device.getStateSnapshot().block().getState());
            assertNull(device.getStateSnapshot().block().getValueSince());
            assertNull(storage.getConfig(DefaultDeviceOperator.STATE_SNAPSHOT).block());
            device.putState(state).block();
            assertNull(device.getStateSnapshot().block().getValueSince());
        }
    }
    @Test public void sameStateKeepsUnknownSinceWhileLifecycleMirrorsKeepOldBehavior() {
        TestConfigStorage storage = new TestConfigStorage();
        storage.setConfig("state",DeviceState.offline).block();
        storage.setConfig("offlineTime",1L).block();
        DefaultDeviceOperator d=operator(storage);
        d.offline().block();
        assertNull(d.getStateSnapshot().block().getValueSince());
        assertTrue(d.getOfflineTime().block()>1);
        d.online("node", "session").block();
        Long since=d.getStateSnapshot().block().getValueSince();
        long future=System.currentTimeMillis()+100000;
        assertTrue(d.online("node",null,future).block());
        assertEquals(Long.valueOf(future),d.getOnlineTime().block());
        assertEquals(since,d.getStateSnapshot().block().getValueSince());
        d.online("node","session",null).block();
        assertTrue(d.getOnlineTime().block()<future);
        assertEquals(since,d.getStateSnapshot().block().getValueSince());
    }
    @Test public void putStateHasNoRoutingOrTimeSideEffects() {
        TestConfigStorage s=new TestConfigStorage(); DefaultDeviceOperator d=operator(s);
        d.online("node","session","address").block(); Long time=d.getOnlineTime().block();
        d.putState(DeviceState.offline).block();
        assertEquals("node",d.getConnectionServerId().block());
        assertEquals("session",d.getSessionId().block());
        assertNull(d.getOfflineTime().block()); assertEquals(time,d.getOnlineTime().block());
    }
    @Test public void explicitTimedFirstConnectionRestartsAStaleOnlinePeriod() {
        TestConfigStorage storage=new TestConfigStorage();DefaultDeviceOperator d=operator(storage);
        storage.setConfig("state",DeviceState.online).block();
        assertNull(d.getStateSnapshot().block().getValueSince());
        long first=System.currentTimeMillis()-2000;d.online("node",null,first).block();
        assertEquals(Long.valueOf(first),d.getStateSnapshot().block().getValueSince());
        d.online("peer",null,-1).block();assertEquals(Long.valueOf(first),d.getStateSnapshot().block().getValueSince());
        long second=first+1000;d.online("new",null,second).block();
        assertEquals(Long.valueOf(second),d.getStateSnapshot().block().getValueSince());
        d.online("new",null,second).block();assertEquals(Long.valueOf(second),d.getStateSnapshot().block().getValueSince());
    }
    @Test public void conditionalLifecycleOfflineRejectsStaleRevisionAndClearsRouteAtomically() {
        DefaultDeviceOperator d=operator(new TestConfigStorage()); d.online("node","session").block();
        DeviceStateSnapshot before=d.getStateSnapshot().block();
        d.online("node","session").block();
        assertNull(d.compareAndSetState(before.getRevision(),DeviceState.offline,100L).block());
        DeviceStateSnapshot current=d.getStateSnapshot().block();
        DeviceStateSnapshot closed=d.compareAndSetState(current.getRevision(),DeviceState.offline,100L).block();
        assertEquals(Long.valueOf(100),closed.getValueSince());
        assertEquals("",d.getConnectionServerId().block()); assertEquals("",d.getSessionId().block());
        assertNotNull(d.getOfflineTime().block());
        assertEquals(Long.valueOf(100),d.compareAndSetState(closed.getRevision(),DeviceState.offline,200L).block().getValueSince());
    }
    @Test public void genericWritesAndDeletesMaintainSnapshotAndReturnRemovedValue() {
        TestConfigStorage s=new TestConfigStorage(); DefaultDeviceOperator d=operator(s);
        Map<String,Object> updates=new HashMap<>(); updates.put("state",DeviceState.online);updates.put("extra","ok");
        assertTrue(d.setConfigs(updates).block());assertEquals("ok",d.getConfig("extra").block().asString());
        long rev=d.getStateSnapshot().block().getRevision();
        assertEquals(Byte.valueOf(DeviceState.online),d.getAndRemoveConfig("state").block().as(Byte.class));
        assertNull(d.getAndRemoveConfig("state").block());
        assertEquals(DeviceState.unknown,d.getState().block().byteValue());
        assertEquals(DeviceState.unknown,d.getStateSnapshot().block().getState());
        assertTrue(d.getStateSnapshot().block().getRevision()>rev);
        d.putState(DeviceState.online).block();
        assertTrue(d.removeConfigs(Arrays.asList("state","extra")).block());
        assertNull(d.getConfig("extra").block()); assertEquals(DeviceState.unknown,d.getStateSnapshot().block().getState());
    }
    @Test public void legacyProviderRetainsFalseSignalsAndDoesNotPretendConditionalSupport() {
        TestConfigStorage s=new TestConfigStorage(){
            @Override public boolean supportsAtomicUpdates(){return false;}
            @Override public Mono<Boolean> setConfig(String key,Object value){return Mono.just(false);}
            @Override public Mono<Boolean> setConfigs(Map<String,Object> values){return Mono.just(false);}
        };
        DefaultDeviceOperator d=operator(s);
        assertFalse(d.putState(DeviceState.unknown).block());
        assertFalse(d.online("node","session").block());assertFalse(d.offline().block());
        Map<String,Object> m=new HashMap<>();m.put("state",DeviceState.online);m.put("extra","new");
        assertFalse(d.setConfigs(m).block());assertNull(d.getConfig("extra").block());
        try {d.compareAndSetState(0,DeviceState.offline,null).block();fail();}catch(UnsupportedOperationException expected){}
        assertNull(d.getStateSnapshot().block().getValueSince());
    }
    @Test public void concurrentWritersAdvancePersistentWholeFacts() {
        DefaultDeviceOperator d=operator(new TestConfigStorage());
        Flux.range(0,64).flatMap(i->d.offline().subscribeOn(Schedulers.parallel()),8).blockLast();
        assertEquals(64,d.getStateSnapshot().block().getRevision());
        assertEquals(DeviceState.offline,d.getStateSnapshot().block().getState());
    }
    @Test public void oldEightFieldJsonRetainsFactAndDropsConnectionOwnership() {
        TestConfigStorage s=new TestConfigStorage();
        s.setConfig(DefaultDeviceOperator.STATE_SNAPSHOT,"{\"state\":1,\"valueSince\":10,\"timestamp\":20,\"revision\":30,\"sessionRevision\":99,\"connectionServerId\":\"old\",\"sessionId\":\"s\",\"sessionTimestamp\":5}").block();
        DefaultDeviceOperator d=operator(s); assertEquals(30,d.getStateSnapshot().block().getRevision());
        assertEquals(Long.valueOf(10),d.getStateSnapshot().block().getValueSince());
        assertNull(d.getConnectionServerId().block());
        assertEquals(DeviceState.unknown,d.getState().block().byteValue());
        d.putState(DeviceState.online).block();
        assertEquals(31,d.getStateSnapshot().block().getRevision());
        assertFalse(s.getConfig(DefaultDeviceOperator.STATE_SNAPSHOT).block().asString().contains("session"));
    }
    @Test public void oldJsonWithoutSinceCanBeUpdatedAndRemovedWithoutLosingLongRevision() {
        TestConfigStorage storage = new TestConfigStorage();
        storage.setConfig("state", DeviceState.offline).block();
        String original = "{\"revision\":9007199254740993,\"state\":-1,\"timestamp\":20}";
        storage.setConfig(DefaultDeviceOperator.STATE_SNAPSHOT, original).block();
        DefaultDeviceOperator device = operator(storage);
        DeviceStateSnapshot before = device.getStateSnapshot().block();
        assertEquals(9007199254740993L, before.getRevision());
        assertNull(before.getValueSince());
        assertEquals(original, storage.getConfig(DefaultDeviceOperator.STATE_SNAPSHOT).block().asString());
        DeviceStateSnapshot updated = device.compareAndSetState(before.getRevision(), DeviceState.offline, null).block();
        assertEquals(9007199254740994L, updated.getRevision());
        assertNull(updated.getValueSince());
        assertEquals(Byte.valueOf(DeviceState.offline), device.getAndRemoveConfig("state").block().as(Byte.class));
        assertEquals(DeviceState.unknown, device.getStateSnapshot().block().getState());
        assertEquals(9007199254740995L, device.getStateSnapshot().block().getRevision());
    }
    @Test public void routeAndStateReadsUseOnlyScalarKeys() {
        List<String> reads=new ArrayList<>();TestConfigStorage s=new TestConfigStorage(){
            @Override public Mono<Value> getConfig(String key){reads.add(key);return super.getConfig(key);}
        };DefaultDeviceOperator d=operator(s);d.getState().block();d.getSessionId().block();d.getConnectionServerId().block();
        assertEquals(Arrays.asList("state","sessionId","connectionServerId"),reads);
    }
}
