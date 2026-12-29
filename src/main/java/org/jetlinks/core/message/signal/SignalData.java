package org.jetlinks.core.message.signal;

import com.alibaba.fastjson.JSONObject;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jetlinks.core.metadata.Jsonable;

import java.io.Externalizable;
import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;
import java.io.StreamCorruptedException;

/** 自描述信号块。直接引用描述、帧和样本，交付后调用方不得改写。 */
@Getter
@Setter(AccessLevel.PACKAGE)
@NoArgsConstructor
@AllArgsConstructor
public final class SignalData implements Externalizable, Jsonable {

    private static final long serialVersionUID = 1L;

    private SignalDescriptor descriptor;
    private SignalFrame frame;

    /** 联合校验描述和样本区间，不扫描样本。 */
    public void validate() {
        if (descriptor == null || frame == null) {
            throw new IllegalArgumentException("Missing signal descriptor or frame");
        }
        descriptor.validate();
        frame.validate(descriptor);
    }

    @Override
    @JsonValue
    public JSONObject toJson() {
        JSONObject json = frame == null ? new JSONObject() : frame.toJson();
        if (descriptor != null && descriptor.getChannels() != null) {
            json.put("channelCount", descriptor.getChannels().size());
            json.put("sampleRateHz", descriptor.getSampleRateHz());
        }
        return json;
    }

    @Override
    public void fromJson(JSONObject json) {
        throw new UnsupportedOperationException("Signal frames require binary transport");
    }

    @Override
    public void writeExternal(ObjectOutput out) throws IOException {
        if (descriptor != null && frame != null) {
            validate();
            writeValidated(out);
            return;
        }
        // 完整块以正采样率开头，只有缺字段的独立块使用 0 和两个存在标记。
        out.writeInt(0);
        out.writeBoolean(descriptor != null);
        out.writeBoolean(frame != null);
        if (descriptor != null) descriptor.writeExternal(out);
        if (frame != null) frame.writeExternal(out);
    }

    // 设备上报在写入版本和公共头前已完成联合校验。
    void writeValidated(ObjectOutput out) throws IOException {
        descriptor.writeValidated(out);
        frame.writeExternal(out);
    }

    @Override
    public void readExternal(ObjectInput in) throws IOException {
        readExternal(in, true);
    }

    void readExternal(ObjectInput in, boolean allowPartial) throws IOException {
        int rate = in.readInt();
        if (rate == 0) {
            if (!allowPartial) throw new StreamCorruptedException("Incomplete signal report");
            descriptor = in.readBoolean() ? new SignalDescriptor() : null;
            frame = in.readBoolean() ? new SignalFrame() : null;
            if (descriptor != null && frame != null) {
                throw new StreamCorruptedException("Invalid partial signal data");
            }
            if (descriptor != null) descriptor.readExternal(in);
        } else {
            descriptor = new SignalDescriptor();
            descriptor.readExternal(in, rate);
            frame = new SignalFrame();
        }
        if (frame != null) frame.readExternal(in, descriptor);
    }
}
