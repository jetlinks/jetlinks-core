package org.jetlinks.core.command;

import org.junit.Test;
import reactor.core.publisher.Mono;
import reactor.util.context.Context;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class ContextWriteCommandSupportTest {

    public static class Read extends AbstractCommand<Mono<String>, Read> {
    }

    @Test
    public void exposesOriginalSupportWithoutResolvingTheInvocationContext() {
        CommandSupport source = CommandSupport.create(Read::new,
            ignored -> Mono.deferContextual(context -> Mono.just(context.<String>get("value"))));
        AtomicInteger subscriptions = new AtomicInteger();
        ProxyCommandSupport proxy = new ContextWriteCommandSupport(source,
            Mono.fromSupplier(() -> Context.of("value", "call-" + subscriptions.incrementAndGet())));

        assertSame(source, proxy.getProxyTarget());
        assertSame(source, proxy.unwrap(source.getClass()));
        assertEquals(0, subscriptions.get());
        Mono<String> result = proxy.execute(new Read());
        assertEquals("call-1", result.block());
        assertEquals("call-2", result.block());
    }
}
