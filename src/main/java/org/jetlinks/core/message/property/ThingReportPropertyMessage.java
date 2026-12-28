package org.jetlinks.core.message.property;

import org.jetlinks.core.message.MessageType;
import org.jetlinks.core.message.ThingMessage;
import org.jetlinks.core.things.ThingProperty;
import org.jetlinks.core.things.ThingType;

import javax.annotation.Nullable;
import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 上报设备属性,通常由设备定时上报,方向: 设备->平台
 *
 * @author zhouhao
 * @since 1.0.0
 */
public interface ThingReportPropertyMessage extends ThingMessage, PropertyMessage {

    /**
     * 属性值信息,key为物模型中的属性ID,value为物模型对应的类型值.
     * <p>
     * 注意: value如果是结构体(对象类型),请勿传入在协议包中自定义的对象,应该转为{@link Map}传入.
     */
    Map<String, Object> getProperties();

    /**
     * 属性源的时间戳,表示不同属性值产生的时间戳,单位毫秒
     *
     * @since 1.1.7
     */
    Map<String, Long> getPropertySourceTimes();

    /**
     * 属性状态信息
     *
     * @since 1.1.7
     */
    Map<String, String> getPropertyStates();

    /**
     * 设置成功并设置返回属性值
     *
     * @param properties 属性值
     * @return this
     */
    ThingReportPropertyMessage success(Map<String, Object> properties);

    /**
     * 设置成功并设置返回完整属性值
     *
     * @param properties 属性值
     * @return this
     */
    ThingReportPropertyMessage success(List<ThingProperty> properties);

    /**
     * 将标准上报字段复制到新建的同类消息。消息头和属性相关的 Map 独立，内部的值仍共享。
     *
     * @return 传入的目标消息
     */
    default <T extends ThingReportPropertyMessage> T copyTo(T target) {
        return copyTo(target, null);
    }

    /**
     * 按属性 ID 复制属性值、显式源时间和状态。消息身份与消息头完整复制。
     *
     * @param target      新建的同类消息
     * @param propertyIds 需要复制的属性 ID，null 表示全部
     * @return 传入的目标消息
     */
    default <T extends ThingReportPropertyMessage> T copyTo(T target, @Nullable Set<String> propertyIds) {
        target.thingId(getThingType(), getThingId()).messageId(getMessageId()).timestamp(getTimestamp());
        Map<String, Object> headers = getHeaders();
        if (headers != null) {
            headers.forEach(target::addHeader);
        }
        Map<String, Object> properties = getProperties();
        Map<String, Object> values = copyMap(properties, propertyIds);
        target.properties(values == null && properties != null ? new LinkedHashMap<>() : values);
        target.propertySourceTimes(copyMap(getPropertySourceTimes(), propertyIds));
        target.propertyStates(copyMap(getPropertyStates(), propertyIds));
        return target;
    }

    private static <V> Map<String, V> copyMap(Map<String, V> source, Set<String> propertyIds) {
        if (source == null) return null;
        if (propertyIds == null) return new LinkedHashMap<>(source);
        Map<String, V> result = null;
        for (var entry : source.entrySet()) {
            if (propertyIds.contains(entry.getKey())) {
                if (result == null) result = new LinkedHashMap<>();
                result.put(entry.getKey(), entry.getValue());
            }
        }
        return result;
    }

    default MessageType getMessageType() {
        return MessageType.REPORT_PROPERTY;
    }

    static ReportPropertyMessage forDevice(String deviceId) {
        ReportPropertyMessage message = new ReportPropertyMessage();
        message.setDeviceId(deviceId);
        return message;
    }

    static DefaultReportPropertyMessage forThing(ThingType thingType, String deviceId) {
        DefaultReportPropertyMessage message = new DefaultReportPropertyMessage();
        message.setThingId(deviceId);
        message.setThingType(thingType.getId());
        return message;
    }

    @Override
    default void readExternal(ObjectInput in) throws IOException, ClassNotFoundException {
        ThingMessage.super.readExternal(in);
        PropertyMessage.super.readExternal(in);
    }

    @Override
    default void writeExternal(ObjectOutput out) throws IOException {
        ThingMessage.super.writeExternal(out);
        PropertyMessage.super.writeExternal(out);
    }
}
