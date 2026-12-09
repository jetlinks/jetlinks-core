package org.jetlinks.core.defaults;

import org.jetlinks.core.device.*;
import org.jetlinks.core.message.interceptor.DeviceMessageSenderInterceptor;
import org.junit.Test;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.core.scheduler.Schedulers;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;

public class DeviceStateSnapshotTest {
    private DefaultDeviceOperator operator() {
        return operator(new TestConfigStorage(), device -> Mono.just(DeviceState.online));
    }

    private DefaultDeviceOperator operator(TestConfigStorage storage, DeviceStateChecker checker) {
        TestProtocolSupport protocols = new TestProtocolSupport();
        StandaloneDeviceMessageBroker broker = new StandaloneDeviceMessageBroker();
        return new DefaultDeviceOperator("state-test", new TestProtocolSupport(), id -> Mono.just(storage),
            broker, new TestDeviceRegistry(protocols, broker), DeviceMessageSenderInterceptor.DO_NOTING, checker);
    }

    @Test
    public void repeatedConfirmationPreservesContinuousStart() {
        DefaultDeviceOperator device = operator();
        device.offline().block();
        DeviceStateSnapshot first = device.getStateSnapshot().block();
        device.offline().block();
        DeviceStateSnapshot second = device.getStateSnapshot().block();
        assertNotNull(first.getValueSince());
        assertEquals(first.getValueSince(), second.getValueSince());
        assertEquals(first.getRevision() + 1, second.getRevision());
        assertEquals(DeviceState.offline, second.getState());
    }

    @Test
    public void legacyCurrentValueDoesNotInventAnEarlierStart() {
        TestConfigStorage storage = new TestConfigStorage();
        storage.setConfig("state", DeviceState.offline).block();
        storage.setConfig("offlineTime", 1L).block();
        DefaultDeviceOperator device = operator(storage, ignored -> Mono.just(DeviceState.offline));
        assertNull(device.getStateSnapshot().block().getValueSince());
        device.offline().block();
        assertNull(device.getStateSnapshot().block().getValueSince());
        device.online("node", "session").block();
        assertNotNull(device.getStateSnapshot().block().getValueSince());
        device.offline().block();
        assertNotNull(device.getStateSnapshot().block().getValueSince());
    }

    @Test
    public void oldConnectionCannotCloseReusedSessionId() {
        DefaultDeviceOperator device = operator();
        long now = System.currentTimeMillis();
        DeviceStateSnapshot first = device.claimSession("node", "same-session-id", null, now - 2000, now - 2000,
            device.getStateSnapshot().block()).block();
        DeviceStateSnapshot second = device.claimSession("node", "same-session-id", null, now - 1000, now - 1000, first).block();
        DeviceStateSnapshot current = device.getStateSnapshot().block();
        assertFalse(device.offline(first).block());
        assertEquals(current.getRevision(), device.getStateSnapshot().block().getRevision());
        assertEquals(DeviceState.online, device.getState().block().byteValue());
        assertTrue(device.offline(second).block());
    }

    @Test
    public void laterConfirmationTimeDoesNotRestartSameSession() {
        DefaultDeviceOperator device = operator();
        long start = System.currentTimeMillis() - 2000;
        DeviceStateSnapshot owner = device.claimSession("node", "session", null, start, start,
            device.getStateSnapshot().block()).block();
        device.confirmSession(owner).block();
        assertEquals(Long.valueOf(start), device.getStateSnapshot().block().getValueSince());
        device.online("node", "session", null).block();
        assertEquals(Long.valueOf(start), device.getStateSnapshot().block().getValueSince());
    }

    @Test
    public void legacyOnlineDoesNotInventPhysicalClockOrdering() {
        DefaultDeviceOperator device = operator();
        long now = System.currentTimeMillis();
        device.online("new-node", null, now - 1000).block();
        assertTrue(device.online("old-node", null, now - 2000).block());
        assertTrue(device.online("other-node", null, now - 1000).block());
        DeviceStateSnapshot current = device.getStateSnapshot().block();
        assertEquals("other-node", current.getConnectionServerId());
    }

    @Test
    public void blockingDecoratorPreservesSnapshotAndConnectionFences() {
        DefaultDeviceOperator device = operator();
        BlockingDeviceOperator blocking = new BlockingDeviceOperator(device, java.time.Duration.ofSeconds(2), reactor.util.context.Context.empty());
        long now = System.currentTimeMillis();
        DeviceStateSnapshot first = blocking.claimSession("node", "session", null, now - 1000, now - 1000,
            blocking.getStateSnapshot().block()).block();
        DeviceStateSnapshot second = blocking.claimSession("node", "session", null, now, now, first).block();
        assertEquals(device.getStateSnapshot().block().getValueSince(), blocking.getStateSnapshot().block().getValueSince());
        assertEquals(device.getStateSnapshot().block().getRevision(), blocking.getStateSnapshot().block().getRevision());
        assertFalse(blocking.offline(first).block());
        assertEquals(DeviceState.online, blocking.getState().block().byteValue());
        assertTrue(blocking.offline(second).block());
    }

    @Test
    public void lateCheckCannotOverwriteNewConnection() {
        Sinks.One<Byte> check = Sinks.one();
        DefaultDeviceOperator device = operator(new TestConfigStorage(), ignored -> check.asMono());
        AtomicReference<Byte> result = new AtomicReference<>();
        device.checkState().subscribe(result::set);
        device.online("new-node", "new-session").block();
        check.tryEmitValue(DeviceState.offline);
        assertEquals(Byte.valueOf(DeviceState.online), result.get());
        assertEquals(DeviceState.online, device.getStateSnapshot().block().getState());
    }

    @Test
    public void concurrentWritersKeepPersistentRevisionAndWholeFacts() {
        DefaultDeviceOperator device = operator();
        Flux.range(0, 128).flatMap(i -> device.putState(i % 2 == 0 ? DeviceState.online : DeviceState.offline)
            .subscribeOn(Schedulers.parallel()), 8).blockLast();
        DeviceStateSnapshot snapshot = device.getStateSnapshot().block();
        assertEquals(128, snapshot.getRevision());
        assertNotNull(snapshot.getValueSince());
        assertTrue(snapshot.getValueSince() <= snapshot.getTimestamp());
    }

    @Test
    public void unsupportedStorageKeepsOldActionsWithoutClaimingContinuity() {
        TestConfigStorage storage = new TestConfigStorage() {
            @Override
            public boolean supportsAtomicUpdates() {
                return false;
            }
        };
        DefaultDeviceOperator device = operator(storage, ignored -> Mono.just(DeviceState.online));
        assertTrue(device.online("node", "session").block());
        assertEquals(DeviceState.online, device.getStateSnapshot().block().getState());
        assertNull(device.getStateSnapshot().block().getValueSince());
        assertTrue(device.offline().block());
        assertNull(device.getStateSnapshot().block().getValueSince());
    }

    @Test
    public void directConfigurationStateWritesUseSameOwner() {
        DefaultDeviceOperator device = operator();
        device.setConfig("state", DeviceState.offline).block();
        Long since = device.getStateSnapshot().block().getValueSince();
        device.setConfigs(java.util.Collections.singletonMap("state", DeviceState.offline)).block();
        assertEquals(since, device.getStateSnapshot().block().getValueSince());
        device.putState(DeviceState.unknown).block();
        assertNull(device.getStateSnapshot().block().getValueSince());
    }

    @Test
    public void nonDisconnectStatesKeepTheConnectionRoute() {
        DefaultDeviceOperator device = operator();
        DeviceStateSnapshot owner = device.claimSession("node", "session", null, -1, 1,
            device.getStateSnapshot().block()).block();
        for (byte state : new byte[]{DeviceState.timeout, DeviceState.unknown, 37}) {
            device.putState(state).block();
            assertEquals("node", device.getConnectionServerId().block());
            assertEquals("session", device.getSessionId().block());
            assertEquals(owner.getSessionRevision(), device.getStateSnapshot().block().getSessionRevision());
        }
        assertTrue(device.offline(owner).block());
        assertEquals("", device.getConnectionServerId().block());
    }

    @Test
    public void ownershipRevisionAcceptsSameMillisecondAndReusedIdentityWithoutAdmittingOldOperations() {
        DefaultDeviceOperator device = operator();
        assertFalse(device.confirmSession(device.getStateSnapshot().block()).block());
        assertFalse(device.offline(device.getStateSnapshot().block()).block());
        long time = System.currentTimeMillis() - 1000;
        DeviceStateSnapshot first = device.claimSession("node", "same-id", null, time, time,
            device.getStateSnapshot().block()).block();
        assertTrue(device.confirmSession(first).block());
        assertEquals(first.getValueSince(), device.getStateSnapshot().block().getValueSince());
        DeviceStateSnapshot second = device.claimSession("node", "same-id", null, time, time, first).block();
        assertNotNull(second);
        assertTrue(second.getSessionRevision() > first.getSessionRevision());
        assertFalse(device.confirmSession(first).block());
        assertFalse(device.offline(first).block());
        assertNull(device.claimSession("late", "old", null, time, time, first).block());
        assertTrue(device.confirmSession(second).block());
        assertEquals(second.getSessionRevision(), device.getStateSnapshot().block().getSessionRevision());
    }

    @Test
    public void predecessorOfflineAllowsTakeoverButDisableAndRebuildInvalidateTheCapturedOwner() {
        DefaultDeviceOperator device = operator();
        DeviceStateSnapshot first = device.claimSession("node", "one", null, -1, 100,
            device.getStateSnapshot().block()).block();
        assertTrue(device.offline(first).block());
        DeviceStateSnapshot second = device.claimSession("node", "two", null, -1, 99, first).block();
        assertNotNull(second);
        device.putState(DeviceState.noActive).block();
        device.putState(DeviceState.offline).block();
        assertNull(device.claimSession("node", "late", null, -1, 200, second).block());
        assertFalse(device.confirmSession(second).block());
        assertFalse(device.offline(second).block());
    }

    @Test
    public void casOnlyProviderRemainsLegacyWithoutAnUnsupportedCleanupDependency() {
        TestConfigStorage storage = new TestConfigStorage() {
            @Override public boolean supportsAtomicUpdates() { return false; }
            @Override public Mono<Boolean> compareAndSet(String key, Object expected, java.util.Map<String, Object> updates) {
                return Mono.error(new AssertionError("CAS-only provider must not enable complete snapshots"));
            }
        };
        DefaultDeviceOperator device = operator(storage, ignored -> Mono.just(DeviceState.online));
        DeviceStateSnapshot owner = device.claimSession("node", "session", null, -1, 42,
            device.getStateSnapshot().block()).block();
        assertNotNull(owner);
        assertEquals("node", owner.getConnectionServerId());
        assertEquals("session", owner.getSessionId());
        assertEquals(0, owner.getSessionRevision());
        assertNull(owner.getValueSince());
        assertTrue(device.confirmSession(owner).block());
        assertTrue(device.offline(owner).block());
        assertNull(storage.getConfig(DefaultDeviceOperator.STATE_SNAPSHOT).block());
    }

    @Test
    public void stateReadsOnlyTheMirrorUnlessItIsMissingWhileSnapshotReadsRemainComplete() {
        CountingStorage storage = new CountingStorage();
        DefaultDeviceOperator device = operator(storage, ignored -> Mono.just(DeviceState.online));
        device.online("node", "session").block();
        storage.reads.clear();
        assertEquals(Byte.valueOf(DeviceState.online), device.getState().block());
        assertEquals(java.util.List.of("state"), storage.reads);
        storage.reads.clear();
        assertEquals("session", device.getStateSnapshot().block().getSessionId());
        assertEquals(java.util.List.of(DefaultDeviceOperator.STATE_SNAPSHOT), storage.reads);
        device.removeConfig("state").block();
        storage.reads.clear();
        assertEquals(Byte.valueOf(DeviceState.online), device.getState().block());
        assertEquals(java.util.List.of("state", DefaultDeviceOperator.STATE_SNAPSHOT), storage.reads);
        storage.remove(DefaultDeviceOperator.STATE_SNAPSHOT).block();
        storage.reads.clear();
        assertEquals(Byte.valueOf(DeviceState.unknown), device.getState().block());
        assertEquals(java.util.List.of("state", DefaultDeviceOperator.STATE_SNAPSHOT), storage.reads);
    }

    @Test
    public void legacyMissingStateStillPerformsOnlyOneKeyRead() {
        CountingStorage storage = new CountingStorage() {
            @Override public boolean supportsAtomicUpdates() { return false; }
        };
        DefaultDeviceOperator device = operator(storage, ignored -> Mono.just(DeviceState.online));
        assertEquals(Byte.valueOf(DeviceState.unknown), device.getState().block());
        assertEquals(java.util.List.of("state"), storage.reads);
    }

    private static class CountingStorage extends TestConfigStorage {
        final java.util.List<String> reads = new java.util.ArrayList<>();
        @Override public Mono<org.jetlinks.core.Value> getConfig(String key) {
            return Mono.defer(() -> {
                reads.add(key);
                return super.getConfig(key);
            });
        }
    }
}
