package org.jetlinks.core.utils;

import org.junit.Test;

import java.io.*;
import java.util.List;
import java.util.function.Function;

import static org.junit.Assert.*;

public class SerializerExtensionTest {
    private interface Value { String text(); }
    private record First(String text) implements Value { }
    private record Second(String text) implements Value { }
    private record LateValue(String text) implements Value { }

    @Test
    public void appliesComponentCodecsRegisteredAfterArrayLookup() throws Exception {
        SerializeUtils.lookup(LateValue[].class);
        ObjectOutput[] writer = new ObjectOutput[1];
        ObjectInput[] reader = new ObjectInput[1];
        SerializeUtils.registerSerializer(codec(0x79, LateValue.class, LateValue::new, writer, reader));
        LateValue[] source = {new LateValue("late"), null};
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            writer[0] = output;
            SerializeUtils.writeObject(source, output);
            output.writeUTF("after");
        }
        try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            reader[0] = input;
            Object restored = SerializeUtils.readObject(input);
            assertEquals(LateValue[].class, restored.getClass());
            assertArrayEquals(source, (LateValue[]) restored);
            assertEquals("after", input.readUTF());
        }
    }

    @Test
    public void restoresExtensionCodesAndPassesTheOriginalStreamsToRecordCodecs() throws Exception {
        ObjectOutput[] writer = new ObjectOutput[1];
        ObjectInput[] reader = new ObjectInput[1];
        SerializeUtils.registerSerializer(codec(0x24, First.class, First::new, writer, reader));
        SerializeUtils.registerSerializer(codec(0x25, Second.class, Second::new, writer, reader));
        for (Value value : List.of(new First("first"), new Second("second"))) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (ObjectOutputStream output = new ObjectOutputStream(bytes)) {
                writer[0] = output;
                SerializeUtils.writeObject(value, output);
                output.writeUTF("after");
            }
            try (ObjectInputStream input = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
                reader[0] = input;
                assertEquals(value, SerializeUtils.readObject(input));
                assertEquals("after", input.readUTF());
            }
        }
    }

    private static SerializeUtils.Serializer codec(int code, Class<?> type, Function<String, ?> factory,
                                                   ObjectOutput[] writer, ObjectInput[] reader) {
        return new SerializeUtils.Serializer() {
            public int getCode() { return code; }
            public Class<?> getJavaType() { return type; }
            public void serialize(Object value, ObjectOutput output) {
                assertSame(writer[0], output);
                try {
                    ((ObjectOutputStream) output).writeUnshared(((Value) value).text());
                } catch (IOException e) { throw new UncheckedIOException(e); }
            }
            public Object deserialize(ObjectInput input) {
                assertSame(reader[0], input);
                try {
                    return factory.apply((String) ((ObjectInputStream) input).readUnshared());
                } catch (IOException e) { throw new UncheckedIOException(e); }
                catch (ClassNotFoundException e) { throw new IllegalStateException(e); }
            }
        };
    }
}
