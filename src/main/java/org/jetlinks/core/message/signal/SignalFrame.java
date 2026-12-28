package org.jetlinks.core.message.signal;

import com.alibaba.fastjson.JSONObject;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jetlinks.core.metadata.Jsonable;
import org.jetlinks.core.metadata.types.SignalTimeSource;

import java.io.Externalizable;
import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;
import java.io.StreamCorruptedException;

import static org.jetlinks.core.message.signal.SignalDescriptor.validText;

/**
 * 一次连续采集的样本块。firstSampleIndex 为 runId 内从 0 起算的每通道位置。
 * payload 为原始 byte[] 或与编码匹配的 short[] / float[]，交付后不得修改或回收。
 */
@Getter
@Setter
@NoArgsConstructor
public class SignalFrame implements Externalizable, Jsonable {

    private static final long serialVersionUID = 1L;
    private static final int MAX_BYTES = 16 * 1024 * 1024;
    private static final int BINARY = 0;
    private static final int INT16 = 1;
    private static final int FLOAT32 = 2;

    private String streamId;
    private String runId;
    private long firstSampleIndex;
    private int samplesPerChannel;
    private long firstSampleTimeNs;
    private String timeSource;
    private String quality = "good";

    @JsonIgnore
    private transient Object payload;

    /** 直接接管样本数组。协议包仍须指定时间来源，使用设备时钟时还须设置首样本时间。 */
    public static SignalFrame of(String streamId,
                                 String runId,
                                 long firstSampleIndex,
                                 int samplesPerChannel,
                                 Object payload) {
        SignalFrame frame = new SignalFrame();
        frame.streamId = streamId;
        frame.runId = runId;
        frame.firstSampleIndex = firstSampleIndex;
        frame.samplesPerChannel = samplesPerChannel;
        frame.payload = payload;
        return frame;
    }

    /** 与整条上报共用诊断白名单，避免安全转换按 Bean 属性复制原始样本。 */
    @Override
    @JsonValue
    public JSONObject toJson() {
        JSONObject json = new JSONObject();
        json.put("streamId", streamId);
        json.put("runId", runId);
        json.put("firstSampleIndex", Long.toString(firstSampleIndex));
        json.put("samplesPerChannel", samplesPerChannel);
        json.put("quality", quality);
        return json;
    }

    @Override
    public void fromJson(JSONObject json) {
        throw new UnsupportedOperationException("Signal frames require binary transport");
    }

    void validate(SignalDescriptor descriptor) {
        validatedBytes(descriptor, payloadKind());
    }

    private int payloadKind() {
        if (payload instanceof byte[]) {
            return BINARY;
        }
        if (payload instanceof short[]) {
            return INT16;
        }
        if (payload instanceof float[]) {
            return FLOAT32;
        }
        throw new IllegalArgumentException("Invalid signal payload type");
    }

    private int validatedBytes(SignalDescriptor descriptor, int kind) {
        long bytes = switch (kind) {
            case BINARY -> ((byte[]) payload).length;
            case INT16 -> (long) ((short[]) payload).length * Short.BYTES;
            case FLOAT32 -> (long) ((float[]) payload).length * Float.BYTES;
            default -> throw new IllegalArgumentException("Invalid signal payload type");
        };
        validate(descriptor, kind, bytes);
        return (int) bytes;
    }

    private void validate(SignalDescriptor descriptor, int kind, long bytes) {
        if (!validText(streamId) || !validText(runId) || !validText(quality)
            || !(SignalTimeSource.DEVICE_UTC.name().equals(timeSource) || SignalTimeSource.RECEIVE.name().equals(timeSource))
            || samplesPerChannel <= 0 || firstSampleIndex < 0 || firstSampleIndex > Long.MAX_VALUE - samplesPerChannel
            || firstSampleTimeNs < 0) {
            throw new IllegalArgumentException("Invalid signal frame");
        }
        int width = switch (kind) {
            case BINARY -> Byte.BYTES;
            case INT16 -> Short.BYTES;
            case FLOAT32 -> Float.BYTES;
            default -> throw new IllegalArgumentException("Invalid signal payload type");
        };
        if (bytes <= 0 || bytes > MAX_BYTES || bytes % width != 0) {
            throw new IllegalArgumentException("Invalid signal payload length");
        }
        if (descriptor != null) {
            int rate = descriptor.getSampleRateHz();
            if (samplesPerChannel > 60L * rate
                || firstSampleTimeNs > Long.MAX_VALUE - (samplesPerChannel * 1_000_000_000L + rate - 1) / rate) {
                throw new IllegalArgumentException("Invalid signal time range");
            }
            int sampleWidth = descriptor.sampleWidth();
            if ((kind != BINARY && width != sampleWidth)
                || bytes != (long) samplesPerChannel * descriptor.getChannels().size() * sampleWidth) {
                throw new IllegalArgumentException("Signal payload does not match descriptor");
            }
        }
    }

    @Override
    public void writeExternal(ObjectOutput out) throws IOException {
        int kind = payloadKind();
        int bytes = validatedBytes(null, kind);
        out.writeUTF(streamId);
        out.writeUTF(runId);
        out.writeLong(firstSampleIndex);
        out.writeInt(samplesPerChannel);
        out.writeLong(firstSampleTimeNs);
        out.writeUTF(timeSource);
        out.writeUTF(quality);

        // 原始块保持声明的字节序，数值数组按 ObjectOutput 的标量格式传输并保留浮点原始位。
        out.writeByte(kind);
        out.writeInt(bytes);
        if (kind == BINARY) {
            out.write((byte[]) payload);
        } else if (kind == INT16) {
            for (short value : (short[]) payload) {
                out.writeShort(value);
            }
        } else {
            for (float value : (float[]) payload) {
                out.writeInt(Float.floatToRawIntBits(value));
            }
        }
    }

    @Override
    public void readExternal(ObjectInput in) throws IOException {
        readExternal(in, null);
    }

    /** 整帧读取时传入已校验的描述，在分配样本数组前核对编码、长度和时段。 */
    void readExternal(ObjectInput in, SignalDescriptor descriptor) throws IOException {
        streamId = in.readUTF();
        runId = in.readUTF();
        firstSampleIndex = in.readLong();
        samplesPerChannel = in.readInt();
        firstSampleTimeNs = in.readLong();
        timeSource = in.readUTF();
        quality = in.readUTF();
        int kind = in.readUnsignedByte();
        int bytes = in.readInt();
        try {
            validate(descriptor, kind, bytes);
        } catch (IllegalArgumentException e) {
            throw new StreamCorruptedException(e.getMessage());
        }
        if (kind == BINARY) {
            byte[] data = new byte[bytes];
            in.readFully(data);
            payload = data;
        } else if (kind == INT16) {
            short[] data = new short[bytes / Short.BYTES];
            for (int i = 0; i < data.length; i++) {
                data[i] = in.readShort();
            }
            payload = data;
        } else {
            float[] data = new float[bytes / Float.BYTES];
            for (int i = 0; i < data.length; i++) {
                data[i] = Float.intBitsToFloat(in.readInt());
            }
            payload = data;
        }
    }
}
