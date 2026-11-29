package org.jetlinks.core.utils;

import org.junit.Test;
import java.io.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.*;
import static org.junit.Assert.*;
import static org.jetlinks.core.utils.SerializationTestSupport.assertThrows;

public class RecordSerializationTest {
    private record Leaf(String id, long epoch, BigDecimal decimal) implements Serializable { }
    private record Node(Leaf leaf, Map<String, Leaf> values, List<Leaf> history) implements Serializable { }
    private record Adjusted(int value) implements Serializable { @Override public int value() { return value * 2; } }
    private record Nullable(String id, List<String> items, byte[] bytes) implements Serializable { }
    private record Link(String id, Link next) implements Serializable { }
    private record Reentrant(Leaf value) implements Serializable { }
    private record Signed(Leaf first, Leaf second) { }
    private interface Writer { void write(ObjectOutput output) throws Exception; }

    private static byte[] wire(Writer writer) throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var output = new ObjectOutputStream(bytes)) {
            writer.write(output);
            output.flush();
        }
        return bytes.toByteArray();
    }

    private static byte[] encode(Object value) throws Exception {
        return wire(output -> SerializeUtils.writeObject(value, output));
    }

    private static Object decode(byte[] bytes) throws Exception {
        try (var input = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            return SerializeUtils.readObject(input);
        }
    }

    private static Leaf leaf() {
        return new Leaf(null, 9007199254740993L, new BigDecimal("12345678901234567890.01234567890123456789"));
    }

    @Test
    public void usesLegacyObjectCodeForSerializableRecordsAndSharedReferences() throws Exception {
        Leaf leaf = leaf();
        Node source = new Node(leaf, Map.of("value", leaf), List.of(leaf));
        Node restored = (Node) decode(encode(source));
        assertEquals(source, restored);
        assertSame(restored.leaf(), restored.values().get("value"));
        assertSame(restored.leaf(), restored.history().get(0));
        assertEquals(0x0e, SerializeUtils.lookup(leaf).getCode());
    }


    @Test
    public void preservesReferencesWhenRootIsCollection() throws Exception {
        Leaf value = leaf();
        List<?> restored = (List<?>) decode(encode(List.of(value, value)));
        assertSame(restored.get(0), restored.get(1));
    }


    @Test
    public void preservesOriginalComponentsInsteadOfAccessors() throws Exception {
        assertEquals(new Adjusted(3), decode(encode(new Adjusted(3))));
    }


    @Test
    public void preservesNullEmptyCollectionsAndBinary() throws Exception {
        var source = new Nullable(null, List.of(), new byte[]{0, 1, -1});
        Nullable restored = (Nullable) decode(encode(source));
        assertNull(restored.id());
        assertEquals(List.of(), restored.items());
        assertArrayEquals(source.bytes(), restored.bytes());
        assertNull(((Nullable) decode(encode(new Nullable(null, null, null)))).items());
    }


    @Test
    public void rejectsUnknownCodesInsteadOfReturningNull() throws Exception {
        assertThrows(StreamCorruptedException.class, () -> decode(wire(out -> out.writeByte(0xfc))));
        assertThrows(StreamCorruptedException.class, () -> decode(wire(out -> {
            out.writeByte(0x0c); out.writeByte(0xfc); out.writeInt(0);
        })));
        assertNull(decode(encode(null)));
    }


    @Test
    public void respectsExplicitSerializerAndNestedIndependentStreams() throws Exception {
        SerializeUtils.registerSerializer(new SerializeUtils.Serializer() {
            public int getCode() { return 0x7a; }
            public Class<?> getJavaType() { return Reentrant.class; }
            public void serialize(Object value, ObjectOutput output) {
                try {
                    byte[] bytes = encode(((Reentrant) value).value());
                    output.writeInt(bytes.length); output.write(bytes);
                } catch (Exception error) { throw new IllegalStateException(error); }
            }
            public Object deserialize(ObjectInput input) {
                try {
                    byte[] bytes = new byte[input.readInt()]; input.readFully(bytes);
                    return new Reentrant((Leaf) decode(bytes));
                } catch (Exception error) { throw new IllegalStateException(error); }
            }
        });
        Leaf value = leaf();
        List<?> source = List.of(value, new Reentrant(value), value);
        List<?> restored = (List<?>) decode(encode(source));
        assertEquals(source, restored);
        assertSame(restored.get(0), restored.get(2));
        assertNotSame(restored.get(0), ((Reentrant) restored.get(1)).value());
    }


    @Test
    public void supportsConcurrentNativeCalls() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Object>> calls = new ArrayList<>();
            for (int i = 0; i < 64; i++) calls.add(() -> decode(encode(leaf())));
            for (Future<Object> result : executor.invokeAll(calls)) assertEquals(leaf(), result.get());
        } finally { executor.shutdownNow(); }
    }


    @Test
    public void supportsRecursiveSchemasWithoutAnObjectCycle() throws Exception {
        Link source = new Link("parent", new Link("child", new Link("leaf", null)));
        assertEquals(source, decode(encode(source)));
    }


    @Test
    public void retainsSignedExtensionCodesAndNativeReferences() throws Exception {
        SerializeUtils.registerSerializer(new SerializeUtils.Serializer() {
            public int getCode() { return (byte) 0x9a; }
            public Class<?> getJavaType() { return Signed.class; }
            public void serialize(Object value, ObjectOutput output) {
                Signed signed = (Signed) value;
                SerializeUtils.writeObject(signed.first(), output);
                SerializeUtils.writeObject(signed.second(), output);
            }
            public Object deserialize(ObjectInput input) {
                return new Signed((Leaf) SerializeUtils.readObject(input), (Leaf) SerializeUtils.readObject(input));
            }
        });
        Leaf leaf = leaf();
        Signed restored = (Signed) decode(encode(new Signed(leaf, leaf)));
        assertEquals(leaf, restored.first());
        assertSame(restored.first(), restored.second());
    }


}
