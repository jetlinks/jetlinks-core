package org.jetlinks.core.message.codec.parser;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.jetlinks.core.message.codec.EncodedMessage;
import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class AbstractMessageParserTest {

    static class TestParser extends AbstractMessageParser {

        TestParser(int maxCumulationBytes) {
            super(maxCumulationBytes);
        }

        TestParser(int maxCumulationBytes, long maxIdleMs, int maxUnparsedBytes) {
            super(maxCumulationBytes, maxIdleMs, maxUnparsedBytes);
        }

        @Override
        protected void handle(ByteBuf buf, List<ByteBuf> container) {
            // 简单实现: 每次尽可能读取全部数据作为一帧
            if (buf.isReadable()) {
                container.add(buf.readRetainedSlice(buf.readableBytes()));
            }
        }
    }

    /** 仅当缓冲区至少 minFrameSize 字节时才取一帧 */
    static class MinSizeParser extends AbstractMessageParser {
        private final int minFrameSize;

        MinSizeParser(int maxCumulationBytes, long maxIdleMs, int maxUnparsedBytes, int minFrameSize) {
            super(maxCumulationBytes, maxIdleMs, maxUnparsedBytes);
            this.minFrameSize = minFrameSize;
        }

        @Override
        protected void handle(ByteBuf buf, List<ByteBuf> container) {
            if (buf.readableBytes() >= minFrameSize) {
                container.add(buf.readRetainedSlice(minFrameSize));
            }
        }
    }

    @Test
    public void shouldAcceptWhenUnderLimit() {
        int max = 16;
        TestParser parser = new TestParser(max);
        ByteBuf buf = Unpooled.buffer(8);
        buf.writeZero(8);
        try {
            List<? extends EncodedMessage> messages = parser.handle(EncodedMessage.simple(buf));
            assertEquals(1, messages.size());
            assertTrue(messages.get(0).getLength() <= max);
        } finally {
            parser.dispose();
            buf.release();
        }
    }

    @Test
    public void shouldCompactConsumedBytesDuringContinuousResynchronization() {
        int[] maximumCapacity = {0};
        AbstractMessageParser parser = new AbstractMessageParser(1024) {
            @Override
            protected void handle(ByteBuf buffer, List<ByteBuf> frames) {
                maximumCapacity[0] = Math.max(maximumCapacity[0], buffer.capacity());
                if (buffer.readableBytes() > 1) {
                    buffer.skipBytes(buffer.readableBytes() - 1);
                }
            }
        };
        try {
            for (int i = 0; i < 4096; i++) {
                ByteBuf input = Unpooled.buffer(64).writeZero(64);
                try {
                    assertTrue(parser.handle(EncodedMessage.simple(input)).isEmpty());
                } finally {
                    input.release();
                }
            }
            assertTrue("consumed bytes must not accumulate in capacity", maximumCapacity[0] <= 1024);
        } finally {
            parser.dispose();
        }
    }

    @Test
    public void shouldNotOverwriteOutstandingRetainedFrameWhenCompacting() {
        MinSizeParser parser = new MinSizeParser(1024, 0, 0, 2);
        ByteBuf first = Unpooled.wrappedBuffer(new byte[]{1, 2, 3});
        ByteBuf second = Unpooled.wrappedBuffer(new byte[]{4, 5});
        ByteBuf firstFrame = null;
        ByteBuf secondFrame = null;
        try {
            firstFrame = parser.handle(EncodedMessage.simple(first)).get(0).getPayload();
            secondFrame = parser.handle(EncodedMessage.simple(second)).get(0).getPayload();
            assertEquals(1, firstFrame.getByte(0));
            assertEquals(2, firstFrame.getByte(1));
            assertEquals(3, secondFrame.getByte(0));
            assertEquals(4, secondFrame.getByte(1));
        } finally {
            if (firstFrame != null) firstFrame.release();
            if (secondFrame != null) secondFrame.release();
            first.release();
            second.release();
            parser.dispose();
        }
    }

    @Test
    public void shouldContinueAfterDiscardingWithoutEmittingAFrame() {
        AbstractMessageParser parser = new AbstractMessageParser(1024) {
            @Override
            protected void handle(ByteBuf buffer, List<ByteBuf> frames) {
                if (buffer.getByte(buffer.readerIndex()) == 0) {
                    buffer.skipBytes(1);
                } else if (buffer.readableBytes() >= 2) {
                    frames.add(buffer.readRetainedSlice(2));
                }
            }
        };
        ByteBuf input = Unpooled.wrappedBuffer(new byte[]{0, 0, 1, 2});
        List<? extends EncodedMessage> frames = List.of();
        try {
            frames = parser.handle(EncodedMessage.simple(input));
            assertEquals(1, frames.size());
            assertEquals(1, frames.get(0).getPayload().getByte(0));
        } finally {
            frames.forEach(frame -> frame.getPayload().release());
            input.release();
            parser.dispose();
        }
    }

    @Test(expected = IllegalStateException.class)
    public void shouldThrowWhenExceedLimit() {
        int max = 16;
        TestParser parser = new TestParser(max);
        ByteBuf buf = Unpooled.buffer(max + 1);
        buf.writeZero(max + 1);
        try {
            parser.handle(EncodedMessage.simple(buf));
        } finally {
            parser.dispose();
            buf.release();
        }
    }

    /** 兜底: maxUnparsedBytes 超过阈值时丢弃缓冲区, 下次从新数据重新开始 */
    @Test
    public void shouldResetBufferWhenUnparsedBytesExceedsLimit() {
        int maxUnparsed = 10;
        MinSizeParser parser = new MinSizeParser(1024, 0, maxUnparsed, 20);
        try {
            // 发送 15 字节, 不足 20 不解析, 剩余 15 >= 10 触发重置
            ByteBuf first = Unpooled.buffer(15);
            first.writeZero(15);
            List<? extends EncodedMessage> out1 = parser.handle(EncodedMessage.simple(first));
            assertEquals(0, out1.size());
            first.release();
            // 再发送 20 字节, 应作为全新缓冲区解析出一帧 20 字节(而非 15+20=35)
            ByteBuf second = Unpooled.buffer(20);
            second.writeZero(20);
            List<? extends EncodedMessage> out2 = parser.handle(EncodedMessage.simple(second));
            assertEquals(1, out2.size());
            assertEquals(20, out2.get(0).getPayload().readableBytes());
            out2.get(0).getPayload().release();
            second.release();
        } finally {
            parser.dispose();
        }
    }
}

