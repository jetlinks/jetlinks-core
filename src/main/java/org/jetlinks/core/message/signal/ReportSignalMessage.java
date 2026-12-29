package org.jetlinks.core.message.signal;

import com.alibaba.fastjson.JSONObject;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Getter;
import org.hswebframework.web.bean.FastBeanCopier;
import org.jetlinks.core.message.ChildDeviceMessage;
import org.jetlinks.core.message.CommonDeviceMessage;
import org.jetlinks.core.message.Message;
import org.jetlinks.core.message.MessageType;

import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;
import java.io.StreamCorruptedException;

import static org.jetlinks.core.message.signal.SignalDescriptor.validText;

/**
 * 自描述的设备上行信号帧。每帧至多 256 路、60 秒、16 MiB 样本。
 * 仅二进制传输包含样本，JSON 用于诊断，不能据此恢复原帧。
 */
public class ReportSignalMessage extends CommonDeviceMessage<ReportSignalMessage>
    implements Message.UplinkOnly, Message.HideEnvelopeHeaders {

    private static final long serialVersionUID = 1L;
    private static final int VERSION = 1;

    @Getter
    @JsonIgnore
    private final SignalData signalData = new SignalData();

    public SignalDescriptor getDescriptor() {
        return signalData.getDescriptor();
    }

    public void setDescriptor(SignalDescriptor descriptor) {
        signalData.setDescriptor(descriptor);
    }

    public SignalFrame getFrame() {
        return signalData.getFrame();
    }

    public void setFrame(SignalFrame frame) {
        signalData.setFrame(frame);
    }

    /** 直接引用描述和帧，固定采样配置可在多帧之间只读复用。 */
    public static ReportSignalMessage create(String deviceId, SignalDescriptor descriptor, SignalFrame frame) {
        ReportSignalMessage message = new ReportSignalMessage().deviceId(deviceId);
        message.setDescriptor(descriptor);
        message.setFrame(frame);
        return message;
    }

    @Override
    public MessageType getMessageType() {
        return MessageType.REPORT_SIGNAL;
    }

    public static boolean containsSignal(Message message) {
        return Message.contains(message, ReportSignalMessage.class);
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

    @Override
    @JsonValue
    public JSONObject toJson() {
        JSONObject json = signalData.toJson();
        json.put("messageType", getMessageType().name());
        json.put("deviceId", getDeviceId());
        json.put("timestamp", getTimestamp());
        return json;
    }

    @Override
    public void fromJson(JSONObject json) {
        // 诊断 JSON 只还原消息元信息，复用实例时也不能沿用上一次的样本。
        setDescriptor(null);
        setFrame(null);
        FastBeanCopier.copy(json, this, FastBeanCopier.include("deviceId", "timestamp"));
    }

    /** 校验描述和样本区间，不扫描样本。输入无效时抛出 IllegalArgumentException。 */
    @Override
    public void validate() {
        signalData.validate();
    }

    @Override
    public void writeExternal(ObjectOutput out) throws IOException {
        validate();
        out.writeByte(VERSION);
        super.writeExternal(out);
        signalData.writeValidated(out);
    }

    @Override
    public void readExternal(ObjectInput in) throws IOException, ClassNotFoundException {
        if (in.readUnsignedByte() != VERSION) {
            throw new StreamCorruptedException("Unsupported signal version");
        }
        super.readExternal(in);
        signalData.readExternal(in, false);
    }
}
