package org.jetlinks.core.message.property;

import com.alibaba.fastjson.annotation.JSONField;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.google.common.collect.Maps;
import org.jetlinks.core.metadata.PropertyMetadata;
import org.jetlinks.core.utils.CompositeMap;
import org.jetlinks.core.utils.SerializeUtils;
import org.springframework.util.CollectionUtils;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.beans.Transient;
import java.io.Externalizable;
import java.io.IOException;
import java.io.ObjectInput;
import java.io.ObjectOutput;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 定义属性相关消息操作接口
 *
 * @author zhouhao
 * @see ReportPropertyMessage
 * @see ReadPropertyMessageReply
 * @see WritePropertyMessageReply
 * @since 1.1.7
 */
public interface PropertyMessage extends Externalizable {

    /**
     * 获取全部属性值,key为物模型中的属性ID,value为属性的值
     *
     * @return 属性值Map
     * @see PropertyMetadata#getId()
     */
    @Nullable
    Map<String, Object> getProperties();

    /**
     * 属性源时间信息,key为物模型中的属性ID,value为该属性的Unix时间戳(毫秒)
     *
     * @return 属性源时间信息
     */
    @Nullable
    Map<String, Long> getPropertySourceTimes();

    /**
     * 属性状态信息,key为物模型中的属性ID,value为该属性的状态
     *
     * @return 属性状态信息
     */
    @Nullable
    Map<String, String> getPropertyStates();

    /**
     * 获取消息的Unix时间戳,单位毫秒
     *
     * @return 时间戳
     * @see System#currentTimeMillis()
     */
    long getTimestamp();

    /**
     * 获取指定属性ID的源时间(通常由设备上报该属性产生的时间)
     *
     * @param property 属性ID
     * @return Optional 属性值源间
     */
    default Optional<Long> getPropertySourceTime(@Nonnull String property) {
        Map<String, Long> sourceTime = getPropertySourceTimes();
        if (CollectionUtils.isEmpty(sourceTime)) {
            return Optional.empty();
        }
        return Optional.ofNullable(sourceTime.get(property));
    }

    /**
     * 获取指定属性的状态
     *
     * @param property 属性ID
     * @return Optional 属性状态
     */
    default Optional<String> getPropertyState(@Nonnull String property) {
        Map<String, String> states = getPropertyStates();
        if (CollectionUtils.isEmpty(states)) {
            return Optional.empty();
        }
        return Optional.ofNullable(states.get(property));
    }

    /**
     * 获取属性值
     *
     * @param property 属性ID
     * @return Optional 属性值
     */
    default Optional<Object> getProperty(String property) {
        return Optional
            .ofNullable(getProperties())
            .map(props -> props.get(property));
    }

    /**
     * 获取完整的属性信息(值({@link Property#getValue()}),时间{@link Property#getTimestamp()},状态{@link Property#getState()})
     *
     * @param property 属性ID
     * @return Optional 属性信息
     * @see Property
     */
    default Optional<Property> getCompleteProperty(String property) {
        return this
            .getProperty(property)
            .map(value -> {
                long ts = getPropertySourceTime(property).orElse(getTimestamp());
                String state = getPropertyState(property).orElse(null);
                return SimplePropertyValue.of(property, value, ts, state);
            });
    }

    default Property getCompletePropertyOrNull(String property) {
        return getCompleteProperty(property).orElse(null);
    }

    /**
     * 获取全部完整的属性信息
     *
     * @return 全部属性信息
     */
    @Transient
    @JsonIgnore
    @JSONField(serialize = false)
    default List<Property> getCompleteProperties() {
        Map<String, Object> properties = getProperties();
        if (CollectionUtils.isEmpty(properties)) {
            return Collections.emptyList();
        }
        List<Property> list = new ArrayList<>(properties.size());
        for (Map.Entry<String, Object> entry : properties.entrySet()) {
            long ts = getPropertySourceTime(entry.getKey()).orElse(getTimestamp());
            String state = getPropertyState(entry.getKey()).orElse(null);
            list.add(SimplePropertyValue.of(entry.getKey(), entry.getValue(), ts, state));
        }
        return list;
    }

    PropertyMessage properties(Map<String, Object> properties);

    PropertyMessage propertySourceTimes(Map<String, Long> times);

    PropertyMessage propertyStates(Map<String, String> states);

    /**
     * 复制属性值、显式源时间和状态到独立的 Map，保留值对象的引用。
     * 三张表分别按属性 ID 筛选，允许只有源时间或状态的属性。
     *
     * @param target      覆盖其属性数据，保留消息身份、消息头和回复状态
     * @param propertyIds 需要复制的属性 ID，null 表示全部
     * @return 传入的目标消息
     */
    default <T extends PropertyMessage> T copyPropertiesTo(T target, @Nullable Set<String> propertyIds) {
        Map<String, Object> properties = getProperties();
        Map<String, Object> values = copyEntries(properties, propertyIds);
        target.properties(values == null && properties != null ? new LinkedHashMap<>() : values);
        target.propertySourceTimes(copyEntries(getPropertySourceTimes(), propertyIds));
        target.propertyStates(copyEntries(getPropertyStates(), propertyIds));
        return target;
    }

    private static <V> Map<String, V> copyEntries(Map<String, V> source, @Nullable Set<String> propertyIds) {
        if (source == null) return null;
        if (propertyIds == null) return new LinkedHashMap<>(source);
        // 按键复制没有需要保留的原表，也不按属性值的存在性过滤元数据。
        return replaceEntries(propertyIds, null, source, null);
    }

    /**
     * 增量合并属性值，不修改源时间和状态。
     *
     * @param properties 属性信息
     * @return 合并后的消息
     */
    default PropertyMessage mergeProperties(Map<String, Object> properties) {
        synchronized (this) {
            Map<String, Object> old = getProperties();
            if (old == null) {
                return properties(properties);
            }
            //直接快速合并
            if (old instanceof HashMap
                || old instanceof ConcurrentHashMap
                || old instanceof TreeMap
                || old instanceof Hashtable) {
                old.putAll(properties);
                return this;
            }
            Map<String, Object> copy = new HashMap<>(old);
            copy.putAll(properties);
            return properties(copy);
        }
    }

    /**
     * 用来源消息中指定的属性替换当前值及其显式源时间、状态。未选属性保持原顺序，
     * 选中属性按来源顺序追加。来源中缺失的键将被删除，显式 null 值保留。
     *
     * @param propertyIds 需要替换的属性，空集合不做修改
     * @param source      来源消息，null 表示删除选中属性
     * @return 当前消息
     * @see #mergeProperties(Map)
     */
    default PropertyMessage replaceProperties(Set<String> propertyIds, @Nullable PropertyMessage source) {
        if (propertyIds.isEmpty()) return this;
        synchronized (this) {
            Map<String, Object> values = replaceEntries(propertyIds, getProperties(),
                                                        source == null ? null : source.getProperties(), null);
            if (values == null) values = new LinkedHashMap<>();
            propertySourceTimes(replaceEntries(propertyIds, getPropertySourceTimes(),
                                                source == null ? null : source.getPropertySourceTimes(), values));
            propertyStates(replaceEntries(propertyIds, getPropertyStates(),
                                           source == null ? null : source.getPropertyStates(), values));
            return properties(values);
        }
    }

    private static <V> Map<String, V> replaceEntries(Set<String> ids, Map<String, V> current,
                                                      Map<String, V> source, @Nullable Map<String, Object> values) {
        Map<String, V> result = null;
        if (current != null) {
            for (var entry : current.entrySet()) {
                if (ids.contains(entry.getKey())) continue;
                if (result == null) result = Maps.newLinkedHashMapWithExpectedSize(current.size());
                result.put(entry.getKey(), entry.getValue());
            }
        }
        if (source != null) {
            for (var entry : source.entrySet()) {
                String id = entry.getKey();
                if (!ids.contains(id) || (values != null && !values.containsKey(id))) continue;
                if (result == null) {
                    result = Maps.newLinkedHashMapWithExpectedSize(Math.min(ids.size(), source.size()));
                }
                result.put(id, entry.getValue());
            }
        }
        return result;
    }

    @Override
    default void readExternal(ObjectInput in) throws IOException, ClassNotFoundException {
        properties(SerializeUtils.readMap(in, Maps::newLinkedHashMapWithExpectedSize));
        propertySourceTimes(SerializeUtils.readMap(in, Maps::newLinkedHashMapWithExpectedSize));
        propertyStates(SerializeUtils.readMap(in, Maps::newLinkedHashMapWithExpectedSize));

    }

    @Override
    default void writeExternal(ObjectOutput out) throws IOException {
        SerializeUtils.writeKeyValue(getProperties(), out);
        SerializeUtils.writeKeyValue(getPropertySourceTimes(), out);
        SerializeUtils.writeKeyValue(getPropertyStates(), out);
    }
}
