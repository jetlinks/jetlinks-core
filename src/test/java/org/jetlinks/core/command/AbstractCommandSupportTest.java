package org.jetlinks.core.command;

import org.jetlinks.core.metadata.SimpleFunctionMetadata;
import org.junit.Test;
import reactor.core.publisher.Mono;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;

public class AbstractCommandSupportTest {

    public static class Read extends AbstractCommand<Mono<String>, Read> {
    }

    @Test
    public void staticDeclarationsUseInvocationKeysWithoutCreatingCommands() {
        var support = new AbstractCommandSupport() {};
        var metadata = new SimpleFunctionMetadata();
        metadata.setId("Read");
        CommandHandler<Read, Mono<String>> handler = CommandHandler.of(metadata,
            (command, source) -> Mono.just("unused"),
            () -> { throw new AssertionError("static discovery must not create commands"); });
        support.registerHandler(Read.class, handler);
        support.registerHandler("alias", handler);

        var visits = new AtomicInteger();
        assertEquals(Set.of("Read", "alias"), support.getRegisteredCommandIds(model -> {
            visits.incrementAndGet();
            return "Read".equals(model.getId());
        }));
        assertEquals(2, visits.get());
        assertEquals(Set.of(), support.getRegisteredCommandIds(model -> false));
    }
}
