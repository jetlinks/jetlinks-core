package org.jetlinks.core.message.signal;

import io.netty.buffer.Unpooled;
import org.jetlinks.core.device.DeviceInfo;
import org.jetlinks.core.device.DeviceMessageSender;
import org.jetlinks.core.device.StandaloneDeviceMessageBroker;
import org.jetlinks.core.device.TestDeviceRegistry;
import org.jetlinks.core.device.TestProtocolSupport;
import org.jetlinks.core.enums.ErrorCode;
import org.jetlinks.core.exception.DeviceOperationException;
import org.jetlinks.core.message.BatchMessage;
import org.jetlinks.core.message.ChildDeviceMessage;
import org.jetlinks.core.message.ChildDeviceMessageReply;
import org.jetlinks.core.message.CommonDeviceMessage;
import org.jetlinks.core.message.Message;
import org.jetlinks.core.message.MessageType;
import org.jetlinks.core.message.codec.DefaultTransport;
import org.jetlinks.core.message.codec.DeviceMessageCodec;
import org.jetlinks.core.message.codec.EncodedMessage;
import org.jetlinks.core.message.codec.FromDeviceMessageContext;
import org.jetlinks.core.message.codec.MessageDecodeContext;
import org.jetlinks.core.message.codec.MessageEncodeContext;
import org.jetlinks.core.message.codec.Transport;
import org.jetlinks.core.message.module.DeviceModuleMessage;
import org.jetlinks.core.message.property.ReadPropertyMessage;
import org.jetlinks.core.server.session.LostDeviceSession;
import org.jetlinks.core.utils.SerializeUtils;
import org.jetlinks.core.utils.json.ObjectMappers;
import org.junit.Test;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Externalizable;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.StreamCorruptedException;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public class ReportSignalMessageTest {

    public static ReportSignalMessage sample() {
        return sample(new byte[]{-24, 3, 24, -4, -12, 1, 12, -2});
    }

    private static ReportSignalMessage sample(Object payload) {
        SignalDescriptor descriptor = new SignalDescriptor();
        descriptor.setSampleRateHz(1_000_000);
        descriptor.setCodec("int16");
        descriptor.setByteLayout("LITTLE_ENDIAN");
        descriptor.setChannelLayout("INTERLEAVED");
        descriptor.setValueDomain("RAW");
        SignalDescriptor.Channel x = new SignalDescriptor.Channel();
        x.setId("CH2");
        x.setUnit("m/s²");
        x.setScale(0.001);
        SignalDescriptor.Channel y = new SignalDescriptor.Channel();
        y.setId("CH7");
        y.setOffset(-0.25);
        descriptor.setChannels(List.of(x, y));

        SignalFrame frame = SignalFrame.of("bearing", "r1", 2_000_000, 2, payload);
        frame.setFirstSampleTimeNs(1700000002000000000L);
        frame.setTimeSource("DEVICE_UTC");
        return ReportSignalMessage.create("D1", descriptor, frame).messageId("m100").timestamp(1700000002000L);
    }

    @Test
    public void decodedSamplesOutliveThePacket() {
        ReportSignalMessage original = sample();
        SignalDescriptor descriptor = original.getDescriptor();
        // 已分帧的 TCP 报文包含 8 字节首样本序号，随后每路 2 个 int16 样本。
        var codec = new DeviceMessageCodec() {
            @Override
            public Transport getSupportTransport() {
                return DefaultTransport.TCP;
            }

            @Override
            public Mono<ReportSignalMessage> decode(MessageDecodeContext context) {
                EncodedMessage packet = context.getMessage();
                var data = packet.getPayload();
                int bytes = 2 * descriptor.getChannels().size() * descriptor.sampleWidth();
                if (data.readableBytes() != Long.BYTES + bytes) {
                    return Mono.error(new IllegalArgumentException("Invalid signal packet length"));
                }
                int start = data.readerIndex();
                byte[] samples = packet.getBytes(start + Long.BYTES, bytes);
                SignalFrame frame = SignalFrame.of("bearing", "r1", data.getLong(start), 2, samples);
                frame.setTimeSource("RECEIVE");
                String deviceId = ((FromDeviceMessageContext) context).getSession().getDeviceId();
                return Mono.just(ReportSignalMessage.create(deviceId, descriptor, frame));
            }

            @Override
            public Mono<EncodedMessage> encode(MessageEncodeContext context) {
                return Mono.error(new UnsupportedOperationException());
            }
        };
        var session = new LostDeviceSession("D1", null, codec.getSupportTransport());
        byte[] samples = (byte[]) original.getFrame().getPayload();
        var data = Unpooled.buffer().writeByte(0).writeLong(42).writeBytes(samples).readerIndex(1);
        ReportSignalMessage report;
        try {
            report = codec.decode(FromDeviceMessageContext.of(session, EncodedMessage.simple(data))).block();
            data.setZero(0, data.writerIndex());
        } finally {
            data.release();
        }
        report.validate();
        assertEquals("D1", report.getDeviceId());
        assertSame(descriptor, report.getDescriptor());
        assertEquals(42, report.getFrame().getFirstSampleIndex());
        assertArrayEquals(samples, (byte[]) report.getFrame().getPayload());
    }

    @Test
    public void preservesWireOrdinalsAndIndependentFrames() throws Exception {
        assertEquals(0, MessageType.REPORT_PROPERTY.ordinal());
        assertEquals(16, MessageType.CHILD.ordinal());
        assertEquals(39, MessageType.UNKNOWN.ordinal());
        assertEquals(40, MessageType.REPORT_SIGNAL.ordinal());
        ReportSignalMessage original = sample().addHeader("key", "value");
        for (Message envelope : List.of(original, ChildDeviceMessage.create("parent", original))) {
            ReportSignalMessage copy = ReportSignalMessage.requireSignal(decode(encode(envelope)));
            assertEquals(original.getDescriptor(), copy.getDescriptor());
            assertEquals(original.getHeaders(), copy.getHeaders());
            assertEquals(original.getDeviceId(), copy.getDeviceId());
            assertEquals(original.getMessageId(), copy.getMessageId());
            assertEquals(original.getTimestamp(), copy.getTimestamp());
            assertSampleFrame(original.getFrame(), copy.getFrame());
        }
    }

    @Test
    public void preservesV1WireLayout() throws IOException {
        ReportSignalMessage message = sample();
        CommonDeviceMessage<?> header = new CommonDeviceMessage<>();
        header.setDeviceId(message.getDeviceId());
        header.setMessageId(message.getMessageId());
        header.setTimestamp(message.getTimestamp());
        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(expected)) {
            out.writeByte(MessageType.REPORT_SIGNAL.ordinal());
            out.writeBoolean(true);
            out.writeByte(1);
            header.writeExternal(out);
            message.getDescriptor().writeExternal(out);
            message.getFrame().writeExternal(out);
        }
        assertArrayEquals(expected.toByteArray(), encode(message));
    }

    @Test
    public void roundTripsSignalDataWithoutDeviceEnvelope() throws IOException {
        ReportSignalMessage message = sample();
        SignalData data = new SignalData(message.getDescriptor(), message.getFrame());
        assertSame(data.getDescriptor(), message.getSignalData().getDescriptor());
        assertSame(data.getFrame(), message.getSignalData().getFrame());
        assertArrayEquals(encodeParts(data.getDescriptor(), data.getFrame()), encodeParts(data));
        SignalData copy = roundTrip(data);
        assertEquals(data.getDescriptor(), copy.getDescriptor());
        assertSampleFrame(data.getFrame(), copy.getFrame());

        Map<String, Object> expected = Map.of(
            "streamId", "bearing", "runId", "r1", "firstSampleIndex", "2000000",
            "samplesPerChannel", 2, "quality", "good", "channelCount", 2, "sampleRateHz", 1_000_000);
        assertEquals(expected, SerializeUtils.convertToSafelySerializable(data));
        assertEquals(expected, ObjectMappers.parseJson(ObjectMappers.toJsonString(data), Map.class));
        assertThrows(UnsupportedOperationException.class, () -> data.fromJson(data.toJson()));

        data.getFrame().setPayload(new byte[4]);
        assertThrows(IllegalArgumentException.class, () -> roundTrip(data));
    }

    @Test
    public void standaloneSignalDataRestoresMissingPartsWhenReused() throws IOException {
        var source = sample().getSignalData();
        var descriptorOnly = new SignalData(source.getDescriptor(), null);
        var frameOnly = new SignalData(null, source.getFrame());
        var restored = new SignalData();
        byte[] bytes = encodeParts(source, descriptorOnly, frameOnly, new SignalData());
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            restored.readExternal(in);
            restored.validate();
            restored.readExternal(in);
            assertEquals(source.getDescriptor(), restored.getDescriptor());
            assertNull(restored.getFrame());
            restored.readExternal(in);
            assertNull(restored.getDescriptor());
            assertSampleFrame(source.getFrame(), restored.getFrame());
            restored.readExternal(in);
            assertNull(restored.getDescriptor());
            assertNull(restored.getFrame());
            assertThrows(IllegalArgumentException.class, restored::validate);
        }
    }

    @Test
    public void rejectsPartialDataInDeviceReports() throws Exception {
        ReportSignalMessage message = sample();
        message.setFrame(null);
        assertThrows(IllegalArgumentException.class, () -> encode(message));

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            out.writeByte(1);
            new CommonDeviceMessage<>().deviceId("D1").writeExternal(out);
            message.getSignalData().writeExternal(out);
        }
        try (var in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertThrows(StreamCorruptedException.class, () -> new ReportSignalMessage().readExternal(in));
        }
    }

    @Test
    public void roundTripsDescriptorAndFrameIndependently() throws IOException {
        ReportSignalMessage original = sample();
        SignalDescriptor descriptor = original.getDescriptor();
        descriptor.getChannels().get(0).setUnit("");
        assertEquals(descriptor, roundTrip(descriptor));
        assertSampleFrame(original.getFrame(), roundTrip(original.getFrame()));
    }

    private static void assertSampleFrame(SignalFrame original, SignalFrame frame) {
        assertEquals("bearing", frame.getStreamId());
        assertEquals("r1", frame.getRunId());
        assertEquals(2_000_000, frame.getFirstSampleIndex());
        assertEquals(2, frame.getSamplesPerChannel());
        assertEquals(1700000002000000000L, frame.getFirstSampleTimeNs());
        assertEquals("DEVICE_UTC", frame.getTimeSource());
        assertEquals("good", frame.getQuality());
        assertArrayEquals((byte[]) original.getPayload(), (byte[]) frame.getPayload());
    }

    @Test
    public void preservesNativeArraysAndFloatBits() throws Exception {
        short[] shorts = {Short.MIN_VALUE, 0, 1, Short.MAX_VALUE};
        ReportSignalMessage message = sample(shorts);
        assertSame(shorts, message.getFrame().getPayload());
        ReportSignalMessage copy = (ReportSignalMessage) decode(encode(message));
        assertArrayEquals(shorts, (short[]) copy.getFrame().getPayload());
        assertArrayEquals(shorts, (short[]) roundTrip(message.getFrame()).getPayload());

        SignalDescriptor descriptor = message.getDescriptor();
        descriptor.setCodec("float32");
        descriptor.setByteLayout("BIG_ENDIAN");
        descriptor.setChannelLayout("PLANAR");
        descriptor.setValueDomain("ENGINEERING");
        float[] floats = {Float.intBitsToFloat(0x7fc00012), -0.0f, -0.125f, 1.25f};
        message.getFrame().setPayload(floats);
        copy = (ReportSignalMessage) decode(encode(message));
        assertEquals(descriptor, copy.getDescriptor());
        for (SignalFrame frame : List.of(copy.getFrame(), roundTrip(message.getFrame()))) {
            float[] actual = (float[]) frame.getPayload();
            assertEquals(floats.length, actual.length);
            for (int i = 0; i < floats.length; i++) {
                assertEquals(Float.floatToRawIntBits(floats[i]), Float.floatToRawIntBits(actual[i]));
            }
        }
    }

    @Test
    public void rejectsInvalidFramesBeforeWriting() {
        assertThrows(IllegalArgumentException.class, new ReportSignalMessage()::validate);
        ReportSignalMessage message = sample();
        SignalFrame frame = message.getFrame();
        SignalDescriptor descriptor = message.getDescriptor();
        descriptor.setCodec("unsupported");
        assertThrows(IllegalArgumentException.class, message::validate);
        descriptor.setCodec("int16");
        frame.setFirstSampleIndex(Long.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, message::validate);
        frame.setFirstSampleIndex(0);
        frame.setSamplesPerChannel(Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, message::validate);
        frame.setSamplesPerChannel(2);
        frame.setPayload(new float[4]);
        assertThrows(IllegalArgumentException.class, message::validate);
        frame.setPayload(new short[3]);
        assertThrows(IllegalArgumentException.class, () -> encode(message));
        frame.setPayload(new byte[7]);
        assertThrows(IllegalArgumentException.class, () -> encode(message));
        frame.setPayload(new byte[8]);
        descriptor.getChannels().get(1).setId("CH2");
        assertThrows(IllegalArgumentException.class, message::validate);
        descriptor.setChannels(Collections.nCopies(257, descriptor.getChannels().get(0)));
        assertThrows(IllegalArgumentException.class, message::validate);
    }

    @Test
    public void rejectsInvalidStandalonePayloadHeaders() throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(output)) {
            sample().getFrame().writeExternal(out);
        }
        byte[] bytes = output.toByteArray();
        // v1 载荷类型与字节数。short[] 和 float[] 分别要求 2 和 4 字节对齐。
        for (int[] header : new int[][]{{0, -1}, {0, 0}, {0, 16 * 1024 * 1024 + 1}, {1, 7}, {2, 6}, {3, 8}}) {
            ByteBuffer.wrap(bytes, bytes.length - 13, 5).put((byte) header[0]).putInt(header[1]);
            try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
                assertThrows(Arrays.toString(header), StreamCorruptedException.class, () -> new SignalFrame().readExternal(in));
                assertTrue("样本区应保持未读", in.available() >= 8);
            }
        }
    }

    @Test
    public void rejectsTruncationBadVersionAndLengthBeforeAllocation() throws Exception {
        byte[] bytes = encode(sample());
        assertThrows(IOException.class, () -> decode(Arrays.copyOf(bytes, bytes.length - 1)));
        // 最后 8 个字节为样本，紧邻其前的是帧字节数和载荷类型标记。
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        assertEquals(8, buffer.getInt(bytes.length - 12));
        // 12 字节本身合法但与描述不符，float[] 与 int16 编码不符。
        for (int[] header : new int[][]{{0, Integer.MAX_VALUE}, {0, 12}, {2, 8}}) {
            buffer.position(bytes.length - 13).put((byte) header[0]).putInt(header[1]);
            try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
                assertThrows(Arrays.toString(header), StreamCorruptedException.class, () -> MessageType.readExternal(in));
                assertTrue("样本区应保持未读", in.available() >= 8);
            }
        }

        ByteArrayOutputStream invalid = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(invalid)) {
            out.writeByte(40);
            out.writeBoolean(true);
            out.writeByte(2);
        }
        assertThrows(StreamCorruptedException.class, () -> decode(invalid.toByteArray()));
    }

    @Test
    public void diagnosticsNeverExposeSignalSamplesOrHeaders() {
        ReportSignalMessage signal = sample().messageId("sensitive-message-id").addHeader("secret", "hidden");
        signal.getFrame().setFirstSampleIndex(9_007_199_254_740_993L);
        assertEquals("9007199254740993", signal.toJson().get("firstSampleIndex"));
        ChildDeviceMessage child = ChildDeviceMessage.create("parent", signal).messageId("outer").addHeader("secret", "hidden");
        ChildDeviceMessageReply reply = new ChildDeviceMessageReply();
        reply.addHeader("secret", "hidden");
        reply.setChildDeviceMessage(signal);
        for (Message message : List.of(signal, child, reply)) {
            for (String json : List.of(message.toString(), ObjectMappers.toJsonString(message),
                                       ObjectMappers.toJsonString(SerializeUtils.convertToSafelySerializable(message)))) {
                assertFalse(json.contains("payload"));
                assertFalse(json.contains("hidden"));
                assertFalse(json.contains("sensitive-message-id"));
                Map<?, ?> fields = ObjectMappers.parseJson(json, Map.class);
                assertEquals(signal.toJson(), message == signal ? fields : fields.get("childDeviceMessage"));
            }
        }
        child.setChildDeviceMessage(new ReadPropertyMessage());
        assertTrue(child.toString().contains("hidden"));
        assertTrue(ObjectMappers.toJsonString(child).contains("hidden"));
        assertTrue(ObjectMappers.toJsonString(SerializeUtils.convertToSafelySerializable(child)).contains("hidden"));
    }

    @Test
    public void diagnosticJsonRestoresOnlySignalIdentityAndTime() {
        ReportSignalMessage signal = sample().timestamp(1234);
        var child = ChildDeviceMessage.create("parent", signal);
        var restored = MessageType.<ChildDeviceMessage>convertMessage(child.toJson()).orElseThrow();
        var report = ReportSignalMessage.requireSignal(restored);
        assertEquals(signal.getDeviceId(), report.getDeviceId());
        assertEquals(signal.getTimestamp(), report.getTimestamp());
        assertThrows(IllegalArgumentException.class, report::validate);
        assertThrows(IllegalArgumentException.class, () -> encode(report));

        var json = signal.toJson();
        json.put("descriptor", signal.getDescriptor());
        json.put("frame", signal.getFrame());
        json.put("headers", Map.of("extra", true));
        signal.fromJson(json);
        assertNull(signal.getDescriptor());
        assertNull(signal.getFrame());
        assertFalse(signal.getHeader("extra").isPresent());
    }

    @Test
    public void standaloneFrameOnlyExposesItsSummary() {
        SignalFrame frame = sample().getFrame();
        frame.setFirstSampleIndex(9_007_199_254_740_993L);
        Map<String, Object> expected = Map.of(
            "streamId", "bearing", "runId", "r1", "firstSampleIndex", "9007199254740993",
            "samplesPerChannel", 2, "quality", "good");
        assertEquals(expected, frame.toJson());
        assertEquals(expected, SerializeUtils.convertToSafelySerializable(frame));
        assertEquals(expected, SerializeUtils.convertToSafelySerializable(frame, true));
        assertEquals(expected, ObjectMappers.parseJson(ObjectMappers.toJsonString(frame), Map.class));
        assertThrows(UnsupportedOperationException.class, () -> frame.fromJson(frame.toJson()));
    }

    @Test
    public void incompleteFramesAllowDiagnosticsButRejectBinaryWrites() {
        ReportSignalMessage message = new ReportSignalMessage();
        assertEquals("REPORT_SIGNAL", message.toJson().get("messageType"));
        message.setDescriptor(new SignalDescriptor());
        message.setFrame(new SignalFrame());
        assertFalse(message.toJson().containsKey("channelCount"));
        assertThrows(IllegalArgumentException.class, () -> encode(message));

        ReportSignalMessage missingPayload = sample();
        missingPayload.getFrame().setPayload(null);
        assertThrows(IllegalArgumentException.class, () -> encode(missingPayload));
    }

    @Test
    public void rejectsUnsupportedEnvelopesAndDownlink() {
        ReportSignalMessage signal = sample();
        ChildDeviceMessage child = ChildDeviceMessage.create("parent", signal);
        child.setChildDeviceId("another");
        assertThrows(IllegalArgumentException.class, () -> ReportSignalMessage.requireSignal(child));
        DeviceModuleMessage wrapped = new DeviceModuleMessage().message(BatchMessage.of(List.of(signal)));
        assertTrue(ReportSignalMessage.containsSignal(wrapped));
        assertThrows(IllegalArgumentException.class, () -> ReportSignalMessage.requireSignal(wrapped));
        TestDeviceRegistry registry = new TestDeviceRegistry(new TestProtocolSupport(), new StandaloneDeviceMessageBroker());
        DeviceMessageSender sender = registry.register(DeviceInfo.builder().id("D1").build()).block().messageSender();
        for (var outbound : List.of(signal, child, wrapped)) {
            StepVerifier.create(sender.send(outbound))
                        .expectErrorMatches(e -> e instanceof DeviceOperationException error
                            && error.getCode() == ErrorCode.UNSUPPORTED_MESSAGE)
                        .verify();
        }
    }

    private static byte[] encodeParts(Externalizable... parts) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (var out = new ObjectOutputStream(bytes)) {
            for (Externalizable part : parts) part.writeExternal(out);
        }
        return bytes.toByteArray();
    }

    private static <T extends Externalizable> T roundTrip(T value) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            SerializeUtils.writeObject(value, out);
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            return SerializeUtils.readObjectAs(in);
        }
    }

    private static byte[] encode(Message message) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            MessageType.writeExternal(message, out);
        }
        return bytes.toByteArray();
    }

    private static Message decode(byte[] bytes) throws IOException {
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes))) {
            return MessageType.readExternal(in);
        }
    }
}
