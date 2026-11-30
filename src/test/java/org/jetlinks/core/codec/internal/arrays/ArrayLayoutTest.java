package org.jetlinks.core.codec.internal.arrays;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.jetlinks.core.codec.Codec;
import org.jetlinks.core.codec.Codecs;
import org.jetlinks.core.codec.layout.ByteLayout;
import org.junit.Test;

import static org.junit.Assert.*;

public class ArrayLayoutTest {
    @Test
    public void reorderedElementsKeepTheirOrderAndBufferBounds() {
        check(Codecs.Internal.INT16_ARRAY, ByteLayout.BA,
              new byte[]{1, 0, 2, 0, (byte) 0xfe, (byte) 0xff}, new Short[]{1, 2, -2});
        check(Codecs.Internal.Ieee754Float32_ARRAY, ByteLayout.CD_AB,
              new byte[]{0, 0, 0x3f, (byte) 0x80, 0, 0, (byte) 0xc0, 0x20}, new Float[]{1F, -2.5F});
        check(Codecs.Internal.Ieee754Float64_ARRAY, ByteLayout.LITTLE_ENDIAN,
              new byte[]{0, 0, 0, 0, 0, 0, (byte) 0xf4, 0x3f, 0, 0, 0, 0, 0, 0, 2, (byte) 0xc0}, new Double[]{1.25D, -2.25D});
    }

    private <T> void check(Codec<T[]> codec, ByteLayout layout, byte[] wire, T[] expected) {
        for (boolean direct : new boolean[]{false, true}) {
            ByteBuf buffer = (direct ? Unpooled.directBuffer() : Unpooled.buffer())
                .writeByte(99).writeBytes(wire).writeByte(77);
            buffer.setIndex(1, wire.length + 1);
            try {
                assertSame(buffer, codec.reorder(buffer, layout));
                assertEquals(1, buffer.refCnt());
                assertEquals(1, buffer.readerIndex());
                assertEquals(wire.length + 1, buffer.writerIndex());
                assertEquals(99, buffer.getByte(0));
                assertEquals(77, buffer.getByte(wire.length + 1));
                assertArrayEquals(expected, codec.decode(buffer));
            } finally {
                buffer.release();
            }
        }
        ByteBuf encoded = Unpooled.buffer();
        try {
            codec.encode(expected, encoded);
            codec.reorder(encoded, layout);
            byte[] actual = new byte[encoded.readableBytes()];
            encoded.readBytes(actual);
            assertArrayEquals(wire, actual);
        } finally {
            encoded.release();
        }
    }

    @Test
    public void partialElementCannotChangeTheNextPoint() {
        byte[] bytes = {1, 2, 3, 4, 5, 6};
        ByteBuf payload = Unpooled.wrappedBuffer(bytes.clone());
        try {
            try {
                Codecs.Internal.INT32_ARRAY.reorder(payload, ByteLayout.CD_AB);
                fail("partial element must be rejected");
            } catch (IllegalArgumentException expected) {
                assertEquals(0, payload.readerIndex());
                assertEquals(bytes.length, payload.writerIndex());
                byte[] actual = new byte[payload.readableBytes()];
                payload.getBytes(payload.readerIndex(), actual);
                assertArrayEquals(bytes, actual);
            }
        } finally {
            payload.release();
        }
    }
}
