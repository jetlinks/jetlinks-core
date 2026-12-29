package org.jetlinks.core.message.signal;

import lombok.Data;
import lombok.NoArgsConstructor;
import org.jetlinks.core.codec.layout.ByteLayout;
import org.jetlinks.core.utils.SerializeUtils;

import java.io.Externalizable;
import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;
import java.io.StreamCorruptedException;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 同一时基下的有序通道描述。通道顺序决定样本位置，id 标识通道。
 * 交付后不得再修改描述或通道列表。
 */
@Data
@NoArgsConstructor
public class SignalDescriptor implements Externalizable {

    private static final long serialVersionUID = 1L;
    static final int MAX_CHANNELS = 256;

    private int sampleRateHz;
    private String codec;
    private String byteLayout;
    private String channelLayout;
    private String valueDomain;
    private List<Channel> channels;

    /** RAW 样本按 x * scale + offset 转换，ENGINEERING 样本已经是工程量。 */
    @Data
    public static class Channel {
        private String id;
        private String unit;
        private double scale = 1;
        private double offset;
    }

    /** 同一通道相邻样本在载荷中的标量间距。 */
    public int sampleStride() {
        return "PLANAR".equals(channelLayout) ? 1 : channels.size();
    }

    /** 已校验帧中指定通道的标量下标，offset 为相对帧首的单通道样本数。 */
    public int sampleIndex(SignalFrame frame, int channelIndex, int offset) {
        return "PLANAR".equals(channelLayout)
            ? channelIndex * frame.getSamplesPerChannel() + offset
            : offset * channels.size() + channelIndex;
    }

    public ByteOrder byteOrder() {
        return ByteLayout.LITTLE_ENDIAN.getId().equals(byteLayout) ? ByteOrder.LITTLE_ENDIAN : ByteOrder.BIG_ENDIAN;
    }

    /** @return 单通道单个样本的字节宽度 */
    public int sampleWidth() {
        return sampleWidth(codec);
    }

    public static int sampleWidth(String codec) {
        if ("int16".equals(codec)) {
            return Short.BYTES;
        }
        if ("float32".equals(codec)) {
            return Float.BYTES;
        }
        throw new IllegalArgumentException("Unsupported signal codec");
    }

    static boolean validText(String value) {
        return value != null && value.length() <= 64 && !value.isBlank();
    }

    void validate() {
        sampleWidth();
        if (sampleRateHz <= 0
            || !(ByteLayout.BIG_ENDIAN.getId().equals(byteLayout) || ByteLayout.LITTLE_ENDIAN.getId().equals(byteLayout))
            || !("INTERLEAVED".equals(channelLayout) || "PLANAR".equals(channelLayout))
            || !("RAW".equals(valueDomain) || "ENGINEERING".equals(valueDomain))
            || channels == null || channels.isEmpty() || channels.size() > MAX_CHANNELS) {
            throw new IllegalArgumentException("Invalid signal descriptor");
        }
        Set<String> ids = channels.size() > 1 ? new HashSet<>() : null;
        for (Channel channel : channels) {
            if (channel == null || !validText(channel.id)
                || (ids != null && !ids.add(channel.id))
                || (channel.unit != null && channel.unit.length() > 64)
                || !Double.isFinite(channel.scale) || !Double.isFinite(channel.offset)) {
                throw new IllegalArgumentException("Invalid signal channel");
            }
        }
    }

    @Override
    public void writeExternal(ObjectOutput out) throws IOException {
        validate();
        writeValidated(out);
    }

    // 整帧在写版本和公共头之前已检查过通道唯一性。
    void writeValidated(ObjectOutput out) throws IOException {
        out.writeInt(sampleRateHz);
        out.writeUTF(codec);
        out.writeUTF(byteLayout);
        out.writeUTF(channelLayout);
        out.writeUTF(valueDomain);
        out.writeInt(channels.size());
        for (Channel channel : channels) {
            out.writeUTF(channel.id);
            SerializeUtils.writeNullableUTF(channel.unit, out);
            out.writeDouble(channel.scale);
            out.writeDouble(channel.offset);
        }
    }

    @Override
    public void readExternal(ObjectInput in) throws IOException {
        readExternal(in, in.readInt());
    }

    void readExternal(ObjectInput in, int sampleRateHz) throws IOException {
        this.sampleRateHz = sampleRateHz;
        codec = in.readUTF();
        byteLayout = in.readUTF();
        channelLayout = in.readUTF();
        valueDomain = in.readUTF();
        int count = in.readInt();
        if (count <= 0 || count > MAX_CHANNELS) {
            throw new StreamCorruptedException("Invalid signal channel count");
        }
        channels = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Channel channel = new Channel();
            channel.id = in.readUTF();
            channel.unit = SerializeUtils.readNullableUTF(in);
            channel.scale = in.readDouble();
            channel.offset = in.readDouble();
            channels.add(channel);
        }
        try {
            validate();
        } catch (IllegalArgumentException e) {
            throw new StreamCorruptedException(e.getMessage());
        }
    }
}
