package org.jetlinks.core.annotation.command;

import org.jetlinks.core.command.AbstractCommand;
import org.jetlinks.core.command.CommandMetadataResolver;
import org.jetlinks.core.metadata.MetadataSemantics;
import org.jetlinks.core.utils.MetadataUtils;
import org.junit.Test;

import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Map;

import static org.junit.Assert.*;

public class OperationSemanticsTest {
    @Inherited
    @Retention(RetentionPolicy.RUNTIME)
    @OperationSemantics(operationIdParameter = "requestId", durableIdempotency = true,
        completion = OperationSemantics.Completion.accepted)
    @interface Submit { }

    @Submit
    public static class Send extends AbstractCommand<String, Send> {
        public String getRequestId() { return getOrNull("requestId", String.class); }
    }

    public static class Child extends Send { }

    interface Handler {
        @Submit void send();
        @Submit void submit();
    }

    static class Implementation implements Handler {
        @Override public void send() { }
        @Override @OperationSemantics(operationIdParameter = "id", lookup = "receipt")
        public void submit() { }

        @Submit @OperationSemantics(lookup = "other", operationIdParameter = "id")
        public void conflict() { }
    }

    @Test
    public void commandAndInheritedMethodUseTheSameWireContract() throws Exception {
        var key = MetadataSemantics.OPERATION_PROTOCOL_KEY;
        var expected = Map.of("operationIdParameter", "requestId", "durableIdempotency", true,
                              "completion", "accepted", "resultMode", "value");
        assertEquals(expected, CommandMetadataResolver.resolve(Send.class).getExpands().get(key));
        assertEquals(expected, MetadataUtils.parseExpands(Child.class).get(key));
        assertEquals(expected, MetadataUtils.parseExpands(Implementation.class.getMethod("send")).get(key));
        assertEquals(Map.of("operationIdParameter", "id", "durableIdempotency", false,
                            "lookup", "receipt", "completion", "completed", "resultMode", "value"),
                     MetadataUtils.parseExpands(Implementation.class.getMethod("submit")).get(key));
        assertFalse(MetadataUtils.parseExpands(Object.class).containsKey(key));
    }

    @Test(expected = IllegalArgumentException.class)
    public void conflictingSourcePromisesAreRejected() throws Exception {
        MetadataUtils.parseExpands(Implementation.class.getMethod("conflict"));
    }
}
