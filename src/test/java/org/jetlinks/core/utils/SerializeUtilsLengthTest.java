package org.jetlinks.core.utils;

import org.junit.Test;
import java.io.*;
import java.math.BigInteger;
import java.util.*;
import static org.junit.Assert.*;
import static org.jetlinks.core.utils.SerializationTestSupport.assertThrows;

public class SerializeUtilsLengthTest {
    private interface Writer { void write(ObjectOutput out) throws Exception; }
    private static Object read(Writer writer) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutput out = new ObjectOutputStream(bytes)) { writer.write(out); }
        try (ObjectInput in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return SerializeUtils.readObject(in);
        }
    }
    private static Writer prefix(int code, int length) {
        return out -> {
            out.writeByte(code);
            if (code == 0x21 || code == 0x22) out.writeByte(0);
            if (code == 0x0c) out.writeByte(0x0b);
            if (code == 0x10) out.writeUTF(Object.class.getName());
            if (code == 0x41) out.writeChar('/');
            if (code == 0x09) { out.writeByte(0x12); out.writeInt(3); }
            if (code == 0x0a) out.writeByte(0x12);
            out.writeInt(length);
        };
    }
    @Test
    public void doesNotAllocateFromUntrustedLengths() {
        for (int code : new int[]{0x21,0x22,0x0c,0x0d,0x0f,0x13,0x23,0x11,0x12,0x10,0x40,0x41,0x09,0x0a}) {
            assertThrows("code="+code, EOFException.class, () -> read(prefix(code, Integer.MAX_VALUE)));
            assertThrows("code="+code, StreamCorruptedException.class, () -> read(prefix(code, -1)));
        }
    }
    @Test
    public void rejectsInvalidCollectionAndMapTypes() {
        for (int code : new int[]{0x21,0x22}) {
            for (int type : new int[]{-3,127}) {
                assertThrows(StreamCorruptedException.class, () -> read(out -> {
                    out.writeByte(code); out.writeByte(type); out.writeInt(0);
                }));
            }
        }
    }
    @Test
    public void requiresCompleteBigIntegerPayloads() {
        assertThrows(EOFException.class, () -> read(out -> {
            prefix(0x0a, 4).write(out); out.writeByte(1);
        }));
    }
    @Test
    public void retainsValidBinaryAndCollectionValues() throws Exception {
        byte[] binary = new byte[32769];
        new Random(1).nextBytes(binary);
        BigInteger number = new BigInteger(binary);
        assertEquals(number, read(out -> SerializeUtils.writeObject(number, out)));
        assertArrayEquals(binary, ((java.nio.ByteBuffer) read(out -> {
            out.writeByte(0x12); out.writeInt(binary.length); out.write(binary);
        })).array());
        PriorityQueue<Integer> queue = new PriorityQueue<>(); queue.add(3); queue.add(1);
        assertEquals(1, ((PriorityQueue<?>) read(out -> SerializeUtils.writeObject(queue, out))).poll());
        assertTrue(((PriorityQueue<?>) read(out -> SerializeUtils.writeObject(new PriorityQueue<>(), out))).isEmpty());
    }
}
