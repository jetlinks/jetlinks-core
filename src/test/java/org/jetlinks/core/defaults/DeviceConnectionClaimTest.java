package org.jetlinks.core.defaults;

import org.jetlinks.core.device.*;
import org.jetlinks.core.message.interceptor.DeviceMessageSenderInterceptor;
import org.junit.Test;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import static org.junit.Assert.*;

public class DeviceConnectionClaimTest {
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private DefaultDeviceOperator device(TestConfigStorage storage) {
        var protocols = new TestProtocolSupport(); var broker = new StandaloneDeviceMessageBroker();
        return new DefaultDeviceOperator("claim-test", protocols, id -> Mono.just(storage), broker,
            new TestDeviceRegistry(protocols, broker), DeviceMessageSenderInterceptor.DO_NOTING, d -> Mono.just(DeviceState.online));
    }
    private DeviceConnectionClaim claim(String node, String id) {
        return new DeviceConnectionClaim(node, java.util.UUID.randomUUID().toString(), id, System.currentTimeMillis()+10000);
    }
    @Test public void claimsDoNotPublishOnlineAndOnlyOneNodeCanReserve() {
        var d=device(new TestConfigStorage()); var a=claim("a","first");
        assertNotNull(d.claimConnection("", "", a).block(TIMEOUT));
        assertNull(d.getConnectionServerId().block(TIMEOUT));
        assertNull(d.claimConnection("", "", claim("b","second")).block(TIMEOUT));
        assertNotNull(d.publishConnection(a,"peer",100).block(TIMEOUT));
        assertNull(d.getConnectionClaim().block(TIMEOUT));
        assertEquals("a",d.getConnectionServerId().block(TIMEOUT)); assertEquals("first",d.getSessionId().block(TIMEOUT));
    }
    @Test public void expiredDeclarationCannotPublishAndReplacementFencesOldWriter() {
        var d=device(new TestConfigStorage()); var old=claim("a","old"); old.setExpiresAt(System.currentTimeMillis()-1);
        assertNull(d.claimConnection("", "", old).block(TIMEOUT));
        assertNull(d.publishConnection(old,"old-peer",100).block(TIMEOUT));
        var next=claim("b","new"); assertNotNull(d.claimConnection("", "",next).block(TIMEOUT));
        assertNull(d.publishConnection(old,"old-peer",100).block(TIMEOUT));
        assertNotNull(d.publishConnection(next,"new-peer",200).block(TIMEOUT));
        assertNull(d.publishConnection(old,"old-peer",100).block(TIMEOUT));
        assertEquals("new-peer", d.getAddress().block(TIMEOUT));
    }
    @Test public void renewalRequiresTheCurrentOwnerAndGenerationAndOldCloseCannotRemoveIt() {
        var d=device(new TestConfigStorage()); var first=claim("a","first");
        d.claimConnection("", "",first).block(TIMEOUT);d.publishConnection(first,"first",100).block(TIMEOUT);
        assertNull(d.claimConnection("b", "first",claim("b","wrong")).block(TIMEOUT));
        assertNull(d.claimConnection("a", "old",claim("a","wrong")).block(TIMEOUT));
        var next=claim("a","second");assertNotNull(d.claimConnection("a","first",next).block(TIMEOUT));
        assertNotNull(d.publishConnection(next,"second",-1).block(TIMEOUT));
        assertNull(d.unpublishConnection("a","first").block(TIMEOUT));
        assertNull(d.publishConnection(first,"old",-1).block(TIMEOUT));
        assertEquals("second",d.getSessionId().block(TIMEOUT));
        assertNotNull(d.unpublishConnection("a","second").block(TIMEOUT));
        assertEquals("",d.getConnectionServerId().block(TIMEOUT));
    }
    @Test public void aDelayedPublicationDoesNotRetryAfterAConcurrentNewOwner() {
        AtomicBoolean hold=new AtomicBoolean(); Sinks.Empty<Void> captured=Sinks.empty(),release=Sinks.empty();
        var storage=new TestConfigStorage() {
            @Override public Mono<Boolean> compareAndSet(Map<String,Object> expected,Map<String,Object> updates,long earliest,long deadline) {
                if(hold.compareAndSet(true,false)) {captured.tryEmitEmpty();return release.asMono().then(Mono.defer(()->super.compareAndSet(expected,updates,earliest,deadline)));}
                return super.compareAndSet(expected,updates,earliest,deadline);
            }
        };
        var d=device(storage);var a=claim("a","old");d.claimConnection("", "",a).block(TIMEOUT);hold.set(true);
        StepVerifier.create(d.publishConnection(a,"old",100)).then(()->{
            captured.asMono().block(TIMEOUT);d.online("b","new","new-peer").block(TIMEOUT);release.tryEmitEmpty();
        }).verifyComplete();
        assertEquals("b",d.getConnectionServerId().block(TIMEOUT));assertEquals("new",d.getSessionId().block(TIMEOUT));
    }
    @Test public void authorityLossAndDependencyFailureCannotFallBackToOrdinaryOnline() {
        var storage=new TestConfigStorage();var d=device(storage);var a=claim("a","old");
        d.claimConnection("", "",a).block(TIMEOUT);storage.clear().block(TIMEOUT);
        assertNull(d.publishConnection(a,"old",100).block(TIMEOUT));
        var b=claim("b","new");d.claimConnection("", "",b).block(TIMEOUT);
        assertNull(d.publishConnection(a,"old",100).block(TIMEOUT));
        var failing=device(new TestConfigStorage(){
            @Override public Mono<Boolean> compareAndSet(Map<String,Object> expected,Map<String,Object> updates,long earliest,long deadline) {return Mono.error(new IllegalStateException("unavailable"));}
        });
        StepVerifier.create(failing.claimConnection("", "",claim("a","failed"))).expectErrorMessage("unavailable").verify();
        assertNull(failing.getConnectionServerId().block(TIMEOUT));
    }
    @Test public void deadlineIsCheckedAtActualStorageExecution() {
        AtomicBoolean hold=new AtomicBoolean();
        var storage=new TestConfigStorage(){
            @Override public Mono<Boolean> compareAndSet(Map<String,Object> expected,Map<String,Object> updates,long earliest,long deadline) {
                return hold.get() ? super.compareAndSet(expected,updates,earliest,System.currentTimeMillis()-1) : super.compareAndSet(expected,updates,earliest,deadline);
            }
        };
        var d=device(storage);var a=claim("a","old");d.claimConnection("", "",a).block(TIMEOUT);hold.set(true);
        assertNull(d.publishConnection(a,"old",100).block(TIMEOUT));assertNull(d.getConnectionServerId().block(TIMEOUT));
    }
}
