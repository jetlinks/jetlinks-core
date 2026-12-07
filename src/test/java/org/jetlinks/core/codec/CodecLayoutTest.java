package org.jetlinks.core.codec;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.jetlinks.core.codec.internal.arrays.ArrayCodec;
import org.jetlinks.core.codec.layout.ByteLayout;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.*;

public class CodecLayoutTest {

    @Test
    public void encodedElementsMustMatchTheirDeclaredWidth() {
        for (int written : new int[]{0, 1, 4}) {
            Codec<Short> element = new org.jetlinks.core.codec.internal.Int16() {
                @Override
                public ByteBuf encode(Short value, ByteBuf buffer) {
                    return buffer.writeZero(written);
                }
            };
            ByteBuf buffer = Unpooled.buffer();
            try {
                try {
                    new ArrayCodec<>(element).encode(new Short[]{1, 2}, buffer);
                    fail("incorrect element width must not produce a truncated or shifted wire array");
                } catch (IllegalArgumentException expected) {
                    assertTrue(expected.getMessage().contains("index 0"));
                }
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    public void variableEncodedElementsCannotSilentlyDisappear() {
        ByteBuf buffer = Unpooled.buffer();
        try {
            try {
                new ArrayCodec<>(new org.jetlinks.core.codec.internal.AsciiCodec()).encode(new String[]{"A", ""}, buffer);
                fail("an unframed empty element cannot be recovered from the wire array");
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains("index 1"));
            }
        } finally {
            buffer.release();
        }
    }

    @Test
    public void fixedElementDecoderMustConsumeItsDeclaredWidth() {
        for (int consumed : new int[]{0, 1, 4}) {
            Codec<Short> element = new org.jetlinks.core.codec.internal.Int16() {
                @Override
                public Short decode(ByteBuf payload) {
                    short value = payload.getShort(payload.readerIndex());
                    payload.skipBytes(consumed);
                    return value;
                }
            };
            ByteBuf buffer = Unpooled.wrappedBuffer(new byte[]{0x12, 0x34, 0x56, 0x78});
            try {
                try {
                    new ArrayCodec<>(element).decode(buffer);
                    fail("incorrect element consumption must not publish repeated or skipped array values");
                } catch (IllegalArgumentException expected) {
                    assertTrue(expected.getMessage().contains(element.getId()));
                    assertEquals(1, buffer.refCnt());
                }
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    public void variableElementDecoderMustMakeProgress() {
        Codec<String> peeking = new org.jetlinks.core.codec.internal.AsciiCodec() {
            @Override
            public String decode(ByteBuf payload) {
                return payload.toString(StandardCharsets.US_ASCII);
            }
        };
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[]{'A'});
        try {
            try {
                new ArrayCodec<>(peeking).decode(buffer);
                fail("non-consuming element decoder must fail before growing the result array");
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage().contains(peeking.getId()));
                assertEquals(0, buffer.readerIndex());
                assertEquals(1, buffer.refCnt());
            }
        } finally {
            buffer.release();
        }
    }

    @Test
    public void scalarReorderingDoesNotIncludeFollowingFields() {
        for (boolean direct : new boolean[]{false, true}) {
            ByteBuf buffer = direct ? Unpooled.directBuffer() : Unpooled.buffer();
            try {
                buffer.writeBytes(new byte[]{99, 0x34, 0x12, 0x78, 0x56, 77}).setIndex(1, 5);
                buffer.markReaderIndex();
                buffer.markWriterIndex();
                assertSame(buffer, Codecs.Internal.INT16.reorder(buffer, ByteLayout.LITTLE_ENDIAN));
                assertEquals(1, buffer.readerIndex());
                assertEquals(5, buffer.writerIndex());
                assertEquals(1, buffer.refCnt());
                assertEquals(Short.valueOf((short) 0x1234), Codecs.Internal.INT16.decode(buffer));
                buffer.resetReaderIndex();
                buffer.resetWriterIndex();
                assertEquals(1, buffer.readerIndex());
                assertEquals(5, buffer.writerIndex());
                assertEquals(0x78, buffer.getByte(3));
                assertEquals(0x56, buffer.getByte(4));
                assertEquals(99, buffer.getByte(0));
                assertEquals(77, buffer.getByte(5));
            } finally {
                buffer.release();
            }
        }
    }

    @Test
    public void incompatibleWholeValueLayoutsFailBeforeMutation() {
        rejects(Codecs.Internal.INT32, ByteLayout.BA, new byte[]{1, 2, 3, 4});
        rejects(Codecs.Internal.INT16, ByteLayout.DC_BA, new byte[]{1, 2});
        rejects(Codecs.Internal.INT32, ByteLayout.LITTLE_ENDIAN, new byte[]{1, 2});
        rejects(Codecs.Internal.INT16_ARRAY, ByteLayout.DC_BA, new byte[]{1, 2, 3, 4});
        rejects(Codecs.Internal.INT32_ARRAY, ByteLayout.BA, new byte[0]);
    }

    @Test
    public void runtimeFieldLengthAndWordAlignmentAreChecked() {
        rejects(Codecs.Internal.HEX, ByteLayout.BA, new byte[]{1, 2, 3, 4});
        rejects(Codecs.Internal.HEX, ByteLayout.WORD_REVERSE_2, new byte[]{1, 2, 3});
        assertFalse(Codecs.Internal.INT8.isByteLayoutSupported(ByteLayout.WORD_SWAP_2));
        assertFalse(Codecs.Internal.INT32.isByteLayoutSupported(ByteLayout.wordReverse("three-byte-words", 3)));
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[]{1, 2, 3, 4});
        try {
            Codecs.Internal.HEX.reorder(buffer, ByteLayout.WORD_REVERSE_2);
            assertEquals("02010403", Codecs.Internal.HEX.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    public void variableElementsRequireTheirOwnFramingBeforeReordering() {
        Codec<String> framed = new Codec<String>() {
            public Class<String> forType() { return String.class; }
            public String getId() { return "length-prefixed-text"; }
            public int byteLength() { return -1; }
            public String decode(ByteBuf payload) {
                return payload.readCharSequence(payload.readUnsignedByte(), StandardCharsets.US_ASCII).toString();
            }
            public ByteBuf encode(String value, ByteBuf buffer) {
                byte[] bytes = value.getBytes(StandardCharsets.US_ASCII);
                return buffer.writeByte(bytes.length).writeBytes(bytes);
            }
        };
        Codec<String[]> array = new ArrayCodec<>(framed);
        ByteBuf encoded = Unpooled.buffer();
        try {
            array.encode(new String[]{"", "BC"}, encoded);
            assertArrayEquals(new String[]{"", "BC"}, array.decode(encoded));
        } finally {
            encoded.release();
        }
        byte[] bytes = {1, 'A', 2, 'B', 'C'};
        rejects(array, ByteLayout.LITTLE_ENDIAN, bytes);
        rejects(array, ByteLayout.BA, bytes);
        assertFalse(array.isByteLayoutSupported(ByteLayout.LITTLE_ENDIAN));
        ByteBuf buffer = Unpooled.wrappedBuffer(bytes.clone());
        try {
            assertSame(buffer, array.reorder(buffer, ByteLayout.AB_CD_EF_GH));
            assertArrayEquals(new String[]{"A", "BC"}, array.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test
    public void identityAndExplicitLowLevelWindowsKeepTheirContracts() {
        ByteBuf buffer = Unpooled.wrappedBuffer(new byte[]{1, 2, 3, 4});
        try {
            assertTrue(Codecs.Internal.INT16.isByteLayoutSupported(ByteLayout.AB_CD_EF_GH));
            assertSame(buffer, Codecs.Internal.INT16.reorder(buffer, ByteLayout.AB_CD_EF_GH));
            ByteLayout.BA.reorder(buffer);
            assertEquals(0x02010304, buffer.getInt(0));
        } finally {
            buffer.release();
        }
    }

    private void rejects(Codec<?> codec, ByteLayout layout, byte[] bytes) {
        ByteBuf buffer = Unpooled.wrappedBuffer(bytes.clone());
        try {
            try {
                codec.reorder(buffer, layout);
                fail("expected incompatible layout for " + codec.getId());
            } catch (IllegalArgumentException expected) {
                assertEquals(0, buffer.readerIndex());
                assertEquals(bytes.length, buffer.writerIndex());
                byte[] actual = new byte[bytes.length];
                buffer.getBytes(0, actual);
                assertArrayEquals(bytes, actual);
            }
        } finally {
            buffer.release();
        }
    }
}
