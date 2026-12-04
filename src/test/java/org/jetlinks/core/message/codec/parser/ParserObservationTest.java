package org.jetlinks.core.message.codec.parser;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import org.jetlinks.core.message.codec.EncodedMessage;
import org.junit.Test;

import java.util.List;
import static org.junit.Assert.*;

public class ParserObservationTest {
    @Test public void generatedMetadataDescribesParserValuesAndPreservesTheirMetricSemantics() {
        var definition = org.jetlinks.core.monitor.metrics.MetricSet.of(org.jetlinks.core.message.codec.ParserMetrics.class);
        for (var metric : definition.getMetrics()) {
            assertNotEquals(metric.getId(), metric.getMetadata().getName());
            assertFalse(metric.getMetadata().getDescription().isBlank());
        }
        var input = definition.getMetadata().getProperty("inputBytes").orElseThrow();
        assertEquals("long", input.getValueType().getId());
        assertEquals("B", ((org.jetlinks.core.metadata.UnitSupported) input.getValueType()).getUnit().getSymbol());
        var semantics = input.getExpand("metric").map(java.util.Map.class::cast).orElseThrow();
        assertEquals("counter", semantics.get("kind"));
        assertEquals("input", semantics.get("direction"));
        Parser parser = new Parser(16, 0, 0);
        try {
            var snapshot = parser.observation().sample("parser", List.of(), true);
            assertTrue(snapshot.values().isEmpty());
            var metadata = new com.alibaba.fastjson.JSONObject(snapshot.metadata());
            var field = metadata.getJSONArray("properties").toJavaList(com.alibaba.fastjson.JSONObject.class)
                .stream().filter(value -> "inputBytes".equals(value.getString("id"))).findFirst().orElseThrow();
            assertEquals("输入字节数", field.getString("name"));
            assertTrue(field.getString("description").contains("单位字节"));
        } finally { parser.dispose(); }
    }

    static final class Parser extends AbstractMessageParser {
        Parser(int maximum, long idle, int unparsed) { super(maximum, idle, unparsed); }
        @Override protected void handle(ByteBuf data, List<ByteBuf> frames) {
            while (data.isReadable() && data.getByte(data.readerIndex()) != 0x7e)
                notifyDiscard(data.readSlice(1));
            if (data.readableBytes() >= 3) frames.add(data.readRetainedSlice(3));
        }
    }
    static List<? extends EncodedMessage> input(org.jetlinks.core.message.codec.MessageParser parser, int... bytes) {
        ByteBuf buffer = Unpooled.buffer(bytes.length);
        for (int b : bytes) buffer.writeByte(b);
        try { return parser.handle(EncodedMessage.simple(buffer)); }
        finally { buffer.release(); }
    }

    @Test public void parserReferencesAreTemporaryWhileIdentityAndDefinitionsRemainStable() {
        Parser parser = new Parser(16, 0, 0);
        var first = parser.observation();
        try {
            var frames = input(parser, 0x7e, 1, 2);
            frames.forEach(frame -> frame.getPayload().release());
            var second = parser.observation();
            assertNotSame(first, second);
            assertSame(first.getDefinition(), second.getDefinition());
            var before = first.sample("parser");
            var after = second.sample("parser");
            assertEquals(before.instanceId(), after.instanceId());
            assertEquals(1L, after.values().get("outputFrames").value());
            first.dispose();
            assertEquals(1L, parser.observation().sample("parser").values().get("outputFrames").value());
        } finally { parser.dispose(); }
        assertNull(parser.observation());
    }

    @Test public void detectedParserReplacementPreservesTheWrapperAndChangesOnlyTheSelectedIdentity() {
        Parser first = new Parser(16, 0, 0);
        var detected = new DetectedMessageParser(first);
        var root = detected.observation();
        var before = root.sample("detected", List.of("selected.outputFrames"));
        Parser second = new Parser(16, 0, 0);
        try {
            detected.update(second);
            assertNull(first.observation());
            var frames = input(detected, 0x7e, 1, 2);
            frames.forEach(frame -> frame.getPayload().release());
            var currentRoot = detected.observation();
            assertNotSame(root, currentRoot);
            var after = currentRoot.sample("detected", List.of("selected.outputFrames"));
            assertEquals(before.instanceId(), after.instanceId());
            assertNotEquals(before.observations().get("selected").instanceId(), after.observations().get("selected").instanceId());
            assertEquals(1L, after.observations().get("selected").values().get("outputFrames").value());
        } finally { detected.dispose(); }
        assertNull(detected.observation());
        assertTrue(root.sample("detected").observations().isEmpty());
        assertNull(second.observation());
    }

    @Test public void failedOptionalObserverDoesNotPreventUsingTheSelectedParser() {
        var parser = new org.jetlinks.core.message.codec.MessageParser() {
            @Override public List<? extends EncodedMessage> handle(EncodedMessage message) {
                return List.of(EncodedMessage.simple(message.getPayload().retainedSlice()));
            }
            @Override public org.jetlinks.core.monitor.metrics.ObjectMetrics<?> observation() {
                throw new IllegalStateException("observer unavailable");
            }
            @Override public void dispose() { }
        };
        var detected = new DetectedMessageParser(parser);
        try {
            assertTrue(detected.observation().sample("detected").observations().isEmpty());
            var frames = input(detected, 42);
            try { assertEquals(42, frames.get(0).getPayload().readUnsignedByte()); }
            finally { frames.forEach(frame -> frame.getPayload().release()); }
        } finally { detected.dispose(); }
    }

    @Test public void replacingAParserDoesNotHoldAnObserverLockAcrossItsLifecycleCallback() throws Exception {
        var entered = new java.util.concurrent.CountDownLatch(1);
        var disposing = new java.util.concurrent.CountDownLatch(1);
        var reference = new java.util.concurrent.atomic.AtomicReference<DetectedMessageParser>();
        var first = new AbstractMessageParser() {
            @Override protected void handle(ByteBuf data, List<ByteBuf> frames) {
                entered.countDown();
                try { assertTrue(disposing.await(5, java.util.concurrent.TimeUnit.SECONDS)); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new AssertionError(e); }
                assertNotNull(reference.get().observation());
                frames.add(data.readRetainedSlice(data.readableBytes()));
            }
            @Override public void dispose() { disposing.countDown(); super.dispose(); }
        };
        var detected = new DetectedMessageParser(first);
        reference.set(detected);
        detected.observation();
        var executor = java.util.concurrent.Executors.newFixedThreadPool(2, task -> {
            var thread = new Thread(task, "parser-observer-lifecycle-test");
            thread.setDaemon(true); return thread;
        });
        var handling = executor.submit(() -> input(detected, 42));
        java.util.concurrent.Future<?> changing = null;
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            changing = executor.submit(() -> detected.update(new Parser(16, 0, 0)));
            var frames = handling.get(5, java.util.concurrent.TimeUnit.SECONDS);
            try { assertEquals(42, frames.get(0).getPayload().readUnsignedByte()); }
            finally { frames.forEach(frame -> frame.getPayload().release()); }
            changing.get(5, java.util.concurrent.TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
            if (handling.isDone() && (changing == null || changing.isDone())) detected.dispose();
        }
    }
    @Test public void splitFramesAndNoiseHaveDistinctCountersAndNoFalseFailures() {
        Parser parser = new Parser(16, 0, 0);
        try {
            assertTrue(input(parser, 1, 2, 0x7e).isEmpty());
            assertEquals(1, parser.getBufferedBytes());
            assertNotNull(parser.getUnparsedSince());
            assertEquals(2, parser.getDiscardedBytes());
            assertEquals(0, parser.getParseErrors());
            var frames = input(parser, 3, 4, 0x7e, 5, 6);
            try {
                assertEquals(2, frames.size());
                assertEquals(2, parser.getOutputFrames());
                assertEquals(6, parser.getOutputBytes());
                assertEquals(8, parser.getInputBytes());
                assertEquals(2, parser.getInputChunks());
                assertEquals(0, parser.getBufferedBytes());
                assertEquals(0, parser.getBufferCapacity());
                assertNull(parser.getUnparsedSince());
                assertNull(parser.getLastFailureTime());
                assertNull(parser.getLastFailureReason());
                assertEquals((byte) 0x7e, frames.get(0).getPayload().getByte(0));
            } finally { frames.forEach(frame -> frame.getPayload().release()); }
        } finally { parser.dispose(); }
    }
    @Test public void overflowAndPolicyResetsAreDifferentFromNormalWaitAndDisposal() throws Exception {
        Parser parser = new Parser(2, 0, 0);
        try {
            input(parser, 0x7e, 1);
            assertThrows(IllegalStateException.class, () -> input(parser, 2));
            assertEquals(1, parser.getBufferOverflows());
            assertEquals(1, parser.getParseErrors());
            assertEquals(0, parser.getDiscardedBytes());
            assertEquals("bufferOverflow", parser.getLastFailureReason());
        } finally { parser.dispose(); }
        Parser limited = new Parser(16, 0, 2);
        try {
            input(limited, 0x7e, 1);
            assertEquals(1, limited.getUnparsedResets());
            assertEquals(2, limited.getDiscardedBytes());
            assertEquals(0, limited.getParseErrors());
        } finally { limited.dispose(); }
        Parser idle = new Parser(16, 1, 0);
        try {
            input(idle, 0x7e);
            var field = AbstractMessageParser.class.getDeclaredField("firstUnconsumedTime");
            field.setAccessible(true); field.setLong(idle, 1);
            input(idle, 0x7e);
            assertEquals(1, idle.getIdleResets());
            assertEquals(1, idle.getDiscardedBytes());
            idle.dispose();
            assertNull(idle.observation());
            assertTrue(input(idle, 0x7e).isEmpty());
            assertEquals(0, idle.getBufferedBytes());
        } finally { idle.dispose(); }
    }
}
