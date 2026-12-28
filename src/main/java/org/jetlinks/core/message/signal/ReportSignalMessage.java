package org.jetlinks.core.message.signal;

import com.alibaba.fastjson.JSONAware;
import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.serializer.JSONSerializer;
import com.alibaba.fastjson.serializer.PropertyPreFilter;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Getter;
import lombok.Setter;
import org.jetlinks.core.message.BatchMessage;
import org.jetlinks.core.message.BroadcastMessage;
import org.jetlinks.core.message.ChildDeviceMessage;
import org.jetlinks.core.message.ChildDeviceMessageReply;
import org.jetlinks.core.message.CommonDeviceMessage;
import org.jetlinks.core.message.Message;
import org.jetlinks.core.message.MessageType;
import org.jetlinks.core.message.module.ThingModuleMessage;

import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;
import java.io.StreamCorruptedException;

import static org.jetlinks.core.message.signal.SignalDescriptor.validText;

/**
 * 自描述的设备上行信号帧。每帧至多 256 路、60 秒、16 MiB 样本。
 * 仅二进制传输包含样本，JSON 用于诊断，不能据此恢复原帧。
 */
@Getter
@Setter
public class ReportSignalMessage extends CommonDeviceMessage<ReportSignalMessage> implements JSONAware {

    private static final long serialVersionUID = 1L;
    private static final int VERSION = 1;

    private SignalDescriptor descriptor;
    private SignalFrame frame;

    @Override
    public MessageType getMessageType() {
        return MessageType.REPORT_SIGNAL;
    }

    /** 发送、分流和诊断时必须同时检查外层消息，不能只依赖最外层的消息类型。 */
    public static boolean containsSignal(Message message) {
        return containsSignal(message, 0);
    }

    private static boolean containsSignal(Message message, int depth) {
        if (depth > 64) {
            throw new IllegalArgumentException("Excessive message nesting");
        }
        if (message instanceof ChildDeviceMessage child) {
            return containsSignal(child.getChildDeviceMessage(), depth + 1);
        }
        if (message instanceof ChildDeviceMessageReply reply) {
            return containsSignal(reply.getChildDeviceMessage(), depth + 1);
        }
        if (message instanceof ThingModuleMessage module) {
            return containsSignal(module.getMessage(), depth + 1);
        }
        if (message instanceof BroadcastMessage broadcast) {
            return containsSignal(broadcast.getMessage(), depth + 1);
        }
        if (message instanceof BatchMessage batch && batch.getMessages() != null) {
            for (Message item : batch.getMessages()) {
                if (containsSignal(item, depth + 1)) {
                    return true;
                }
            }
        }
        return message instanceof ReportSignalMessage;
    }

    /**
     * 只接受设备直报或单层子设备上报。此处检查消息内部标识一致性，
     * 设备身份和真实父子关系仍由接收端从可信会话和注册信息验证。
     *
     * @throws IllegalArgumentException 设备标识缺失、不匹配或包装不受支持
     */
    public static ReportSignalMessage requireSignal(Message envelope) {
        if (envelope instanceof ReportSignalMessage signal && validText(signal.getDeviceId())) {
            return signal;
        }
        if (envelope instanceof ChildDeviceMessage child
            && child.getChildDeviceMessage() instanceof ReportSignalMessage signal
            && validText(child.getDeviceId()) && validText(signal.getDeviceId())
            && signal.getDeviceId().equals(child.getChildDeviceId())
            && !signal.getDeviceId().equals(child.getDeviceId())) {
            return signal;
        }
        throw new IllegalArgumentException("Invalid signal envelope");
    }

    /** 兼容直接使用旧 JSON 序列化器输出子设备外壳的诊断路径。 */
    public static final class HeaderFilter implements PropertyPreFilter {
        @Override
        public boolean apply(JSONSerializer serializer, Object source, String name) {
            return !"headers".equals(name) || !(source instanceof Message message) || !containsSignal(message);
        }
    }

    @Override
    @JsonValue
    public JSONObject toJson() {
        JSONObject json = new JSONObject();
        json.put("messageType", getMessageType().name());
        json.put("deviceId", getDeviceId());
        json.put("timestamp", getTimestamp());
        if (descriptor != null && descriptor.getChannels() != null) {
            json.put("channelCount", descriptor.getChannels().size());
            json.put("sampleRateHz", descriptor.getSampleRateHz());
        }
        if (frame != null) {
            json.put("streamId", frame.getStreamId());
            json.put("runId", frame.getRunId());
            json.put("firstSampleIndex", Long.toString(frame.getFirstSampleIndex()));
            json.put("samplesPerChannel", frame.getSamplesPerChannel());
            json.put("quality", frame.getQuality());
        }
        return json;
    }

    /** 兼容旧序列化器，避免按 Bean 属性输出诊断白名单之外的内容。 */
    @Override
    public String toJSONString() {
        return toJson().toJSONString();
    }

    @Override
    public void fromJson(JSONObject json) {
        throw new UnsupportedOperationException("Signal frames require binary transport");
    }

    /** 校验描述和样本区间，不扫描样本。输入无效时抛出 IllegalArgumentException。 */
    @Override
    public void validate() {
        if (descriptor == null || frame == null) {
            throw new IllegalArgumentException("Missing signal descriptor or frame");
        }
        descriptor.validate();
        frame.validate(descriptor);
    }

    @Override
    public void writeExternal(ObjectOutput out) throws IOException {
        validate();
        out.writeByte(VERSION);
        super.writeExternal(out);
        descriptor.writeValidated(out);
        frame.writeExternal(out);
    }

    @Override
    public void readExternal(ObjectInput in) throws IOException, ClassNotFoundException {
        if (in.readUnsignedByte() != VERSION) {
            throw new StreamCorruptedException("Unsupported signal version");
        }
        super.readExternal(in);
        descriptor = new SignalDescriptor();
        descriptor.readExternal(in);
        frame = new SignalFrame();
        frame.readExternal(in, descriptor);
    }
}
