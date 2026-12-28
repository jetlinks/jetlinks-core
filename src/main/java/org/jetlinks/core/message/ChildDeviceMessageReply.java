package org.jetlinks.core.message;

import com.alibaba.fastjson.JSONObject;
import com.alibaba.fastjson.annotation.JSONType;
import com.fasterxml.jackson.annotation.JsonGetter;
import com.google.common.collect.Maps;
import lombok.Getter;
import lombok.Setter;
import org.jetlinks.core.enums.ErrorCode;
import org.jetlinks.core.message.signal.ReportSignalMessage;
import org.jetlinks.core.utils.SerializeUtils;

import javax.annotation.Nonnull;
import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * 子设备消息
 *
 * @author zhouhao
 * @since 1.0.0
 */
@Getter
@Setter
@JSONType(serialzeFilters = ReportSignalMessage.HeaderFilter.class)
public class ChildDeviceMessageReply extends CommonDeviceMessageReply<ChildDeviceMessageReply> {
    private String childDeviceId;

    private Message childDeviceMessage;

    public MessageType getMessageType() {
        return MessageType.CHILD_REPLY;
    }

    @Override
    public ChildDeviceMessageReply error(Throwable e) {
        doWithChildReply(e, DeviceMessageReply::error);
        return super.error(e);
    }

    @Override
    public ChildDeviceMessageReply error(ErrorCode errorCode) {
        doWithChildReply(errorCode, DeviceMessageReply::error);
        return super.error(errorCode);
    }

    @Override
    public ChildDeviceMessageReply message(@Nonnull String message) {
        doWithChildReply(message, DeviceMessageReply::message);
        return super.message(message);
    }

    @Override
    public ChildDeviceMessageReply code(@Nonnull String code) {
        doWithChildReply(code, DeviceMessageReply::code);
        return super.code(code);
    }

    public <T> void doWithChildReply(T arg, BiConsumer<DeviceMessageReply, T> childReplyConsumer) {
        if (childDeviceMessage instanceof DeviceMessageReply) {
            DeviceMessageReply child = ((DeviceMessageReply) childDeviceMessage);
            childReplyConsumer.accept(child, arg);
        }
    }

    @JsonGetter("headers")
    private Map<String, Object> diagnosticHeaders() {
        return ReportSignalMessage.containsSignal(childDeviceMessage) ? null : getHeaders();
    }

    @Override
    public JSONObject toJson() {
        JSONObject json = super.toJson();
        if (ReportSignalMessage.containsSignal(childDeviceMessage)) {
            json.remove("headers");
        }
        if (null != childDeviceMessage) {
            json.put("childDeviceMessage", childDeviceMessage.toJson());
        }
        return json;
    }

    @Override
    public void fromJson(JSONObject jsonObject) {
        super.fromJson(new JSONObject(Maps.filterKeys(jsonObject, k -> !"childDeviceMessage".equals(k))));

        JSONObject json = jsonObject.getJSONObject("childDeviceMessage");
        if (json != null) {
            childDeviceMessage = MessageType
                    .convertMessage(json)
                    .orElse(null);
        }
    }

    @Override
    public void writeExternal(ObjectOutput out) throws IOException {
        super.writeExternal(out);
        SerializeUtils.writeNullableUTF(childDeviceId, out);
        out.writeObject(childDeviceMessage);
    }

    @Override
    public void readExternal(ObjectInput in) throws IOException, ClassNotFoundException {
        super.readExternal(in);
        this.childDeviceId = SerializeUtils.readNullableUTF(in);
        this.childDeviceMessage = (Message) in.readObject();
    }
}
