package org.jetlinks.core.command;

import org.junit.Test;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.ResolvableType;
import reactor.core.publisher.Flux;
import reactor.util.function.Tuple3;
import reactor.util.function.Tuples;

import java.net.URI;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class CommandUtilsTest {

    @Test
    public void test() {

        System.out.println(CommandUtils.getCommandResponseType(new TestCommand()));
        assertTrue(CommandUtils.commandResponsePublisher(new TestCommand()));
        assertTrue(CommandUtils.commandResponseFlux(new TestCommand()));
        assertFalse(CommandUtils.commandResponseMono(new TestCommand()));


        assertEquals(String.class, CommandUtils.getCommandResponseDataType(new TestCommand()).toClass());

        TestCommand cmd = new TestCommand();

        assertEquals("test", cmd.createResponseData("test"));
        assertEquals("123", cmd.createResponseData(123));

    }

    @Test
    public void testUri() {

        String uri = CommandUtils.createCommandURI("testService", "test","Command");
        System.out.println(uri);
        List<Object> tp3 = CommandUtils
            .resolveURL(URI.create(uri),
                        List::of);
        assertEquals("testService", tp3.get(0));
        assertEquals("test", tp3.get(1));
        assertEquals("Command", tp3.get(2));

    }


    public static class TestCommand extends AbstractCommand<Flux<String>, TestCommand> {

    }

    public record Reading(String id) { }
    public static class NestedCommand extends AbstractConvertCommand<Flux<Map<String, List<Reading>>>, NestedCommand> { }
    public static class GenericCommand<T> extends AbstractConvertCommand<Flux<T>, GenericCommand<T>> { }
    public static class ReadingCommand extends GenericCommand<Reading> { }
    public static class NestedGenericCommand<T> extends AbstractConvertCommand<Flux<Map<String, List<T>>>, NestedGenericCommand<T>> { }
    public static class NestedReadingCommand extends NestedGenericCommand<Reading> { }

    @Test
    public void restoresNestedGenericCommandResponsesAndKeepsExplicitConverters() {
        NestedCommand command = new NestedCommand();
        Map<String, List<Reading>> result = (Map<String, List<Reading>>) command.createResponseData(
            Map.of("group", List.of(Map.of("id", "point"))));
        assertEquals("point", result.get("group").get(0).id());
        Reading typed = new Reading("typed");
        Map<String, List<Reading>> retained = (Map<String, List<Reading>>) command.createResponseData(
            Map.of("group", List.of(typed)));
        assertSame(typed, retained.get("group").get(0));

        Object explicit = new Object();
        assertSame(explicit, command.withConverter(value -> explicit).createResponseData(Map.of()));
        assertNull(CommandUtils.convertData(ResolvableType.forClass(String.class), null));
        assertSame(explicit, CommandUtils.convertData(ResolvableType.forClass(Void.class), explicit));
    }

    @Test
    public void respectsDynamicResponseTypes() {
        NestedCommand command = new NestedCommand().withResponseType(ResolvableType.forType(
            new ParameterizedTypeReference<Flux<List<Reading>>>() { }.getType()));
        List<Reading> result = (List<Reading>) command.createResponseData(List.of(Map.of("id", "dynamic")));
        assertEquals("dynamic", result.get(0).id());
    }

    @Test
    public void resolvesInheritedResponseTypeVariables() {
        Reading result = (Reading) new ReadingCommand().createResponseData(Map.of("id", "inherited"));
        assertEquals("inherited", result.id());
        Map<String, List<Reading>> nested = (Map<String, List<Reading>>) new NestedReadingCommand()
            .createResponseData(Map.of("group", List.of(Map.of("id", "nested"))));
        assertEquals("nested", nested.get("group").get(0).id());
    }

    @Test
    public void retainsExplicitArrayComponentTypeBindings() {
        ResolvableType type = ResolvableType.forArrayComponent(
            ResolvableType.forClassWithGenerics(List.class, Reading.class));
        List<Reading>[] result = (List<Reading>[]) CommandUtils.convertData(type,
            List.of(List.of(Map.of("id", "array"))));
        assertEquals("array", result[0].get(0).id());
    }
}
