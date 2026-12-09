package org.jetlinks.core.device;


import com.google.common.collect.Sets;
import org.jetlinks.core.ProtocolSupport;
import org.jetlinks.core.Value;
import org.jetlinks.core.Values;
import org.jetlinks.core.config.ConfigKey;
import org.jetlinks.core.device.session.DeviceSessionManager;
import org.jetlinks.core.metadata.DeviceMetadata;
import org.jetlinks.core.principal.Credential;
import org.jetlinks.core.principal.CredentialType;
import org.jetlinks.core.principal.Identity;
import org.jetlinks.core.principal.Principal;
import org.jetlinks.core.server.session.DeviceSession;
import org.jetlinks.core.things.Thing;
import org.jetlinks.core.things.ThingType;
import reactor.core.publisher.Mono;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Set;

/**
 * 设备操作接口,用于发送指令到设备{@link DeviceOperator#messageSender()}以及获取配置等相关信息
 *
 * @author zhouhao
 * @since 1.0.0
 */
public interface DeviceOperator extends Thing {

    @Override
    default ThingType getType() {
        return DeviceThingType.device;
    }

    /**
     * @return 设备ID
     */
    String getDeviceId();

    /**
     * @return 当前设备连接所在服务器ID，如果设备未上线 {@link DeviceState#online}，则返回<code>null</code>
     */
    Mono<String> getConnectionServerId();

    /**
     * @return 当前设备连接会话ID
     */
    Mono<String> getSessionId();

    /**
     * 获取设备地址,通常是ip地址.
     *
     * @return 地址
     */
    Mono<String> getAddress();

    /**
     * 设置设备地址
     *
     * @param address 地址
     * @return Mono
     */
    Mono<Void> setAddress(String address);

    /**
     * @param state 状态
     * @see DeviceState#online
     */
    Mono<Boolean> putState(byte state);

    /**
     * 获取设备当前缓存的状态,此状态可能与实际的状态不一致.
     *
     * @return 获取当前状态
     * @see DeviceState
     */
    Mono<Byte> getState();

    /** 获取同一版本的当前状态与连续生效起点；旧实现仅提供当前值，起点未知。 */
    default Mono<DeviceStateSnapshot> getStateSnapshot() {
        return getState().map(state -> new DeviceStateSnapshot(state, null, 0, 0, null, null));
    }

    /**
     * 检查设备的真实状态,此操作将检查设备真实的状态.
     * 如果设备协议中指定了{@link ProtocolSupport#getStateChecker()},则将调用指定的状态检查器进行检查.
     * <br>
     * 默认的状态检查逻辑:
     * <br>
     * <img src="doc-files/device-state-check.svg">
     *
     * @see DeviceStateChecker
     */
    Mono<Byte> checkState();

    /**
     * @return 上线时间
     */
    Mono<Long> getOnlineTime();

    /**
     * @return 离线时间
     */
    Mono<Long> getOfflineTime();

    /**
     * 设备上线,通常不需要手动调用
     *
     * @param serverId  设备所在服务ID
     * @param sessionId 会话ID
     */
    default Mono<Boolean> online(String serverId, String sessionId) {
        return online(serverId, sessionId, null);
    }

    Mono<Boolean> online(String serverId, String sessionId, String address);

    /**
     * 设备上线,通常不需要手动调用
     *
     * @param serverId   设备所在服务ID {@link DeviceSessionManager#getCurrentServerId()}
     * @param address    设备地址
     * @param onlineTime 上线时间 {@link DeviceSession#connectTime()} 大于0有效
     */
    Mono<Boolean> online(String serverId, String address, long onlineTime);

    /** 携带会话身份，供有条件的离线转换识别已被接管的旧会话。 */
    default Mono<Boolean> online(String serverId, String sessionId, String address, long onlineTime) {
        return online(serverId, address, onlineTime);
    }

    default Mono<Boolean> online(String serverId, String sessionId, String address, long onlineTime, long sessionTime) {
        return online(serverId, sessionId, address, onlineTime);
    }

    /** 仅接管预期前任；返回本次连接的权威身份，拒绝时为空。旧实现不声明连续性或接管原子性。 */
    default Mono<DeviceStateSnapshot> claimSession(String serverId, String sessionId, String address,
                                                  long onlineTime, long sessionTime, DeviceStateSnapshot expectedSnapshot) {
        return online(serverId, sessionId, address, onlineTime, sessionTime)
            .filter(Boolean.TRUE::equals)
            .flatMap(accepted -> getStateSnapshot()
                .defaultIfEmpty(new DeviceStateSnapshot(DeviceState.online, null, 0, 0, null, null))
                .map(snapshot -> new DeviceStateSnapshot(snapshot.getState(), snapshot.getValueSince(),
                    snapshot.getTimestamp(), snapshot.getRevision(), serverId, sessionId, sessionTime, 0)));
    }

    /** 只确认已经取得的连接身份，不能借确认重新接管。 */
    default Mono<Boolean> confirmSession(DeviceStateSnapshot ownerSnapshot) {
        return online(ownerSnapshot.getConnectionServerId(), ownerSnapshot.getSessionId(), null, -1,
            ownerSnapshot.getSessionTimestamp());
    }

    /**
     * 获取设备自身的配置,如果配置不存在则返回{@link Mono#empty()}
     *
     * @param key 配置Key
     * @return 配置值
     */
    Mono<Value> getSelfConfig(String key);

    /**
     * 获取设备自身的多个配置,不会返回{@link Mono#empty()},通过从{@link Values}中获取对应的值
     *
     * @param keys 配置key列表
     * @return 配置值
     */
    Mono<Values> getSelfConfigs(Collection<String> keys);

    /**
     * 获取设备自身的多个配置
     *
     * @param keys 配置key列表
     * @return 配置值
     */
    default Mono<Values> getSelfConfigs(String... keys) {
        return getSelfConfigs(Arrays.asList(keys));
    }

    /**
     * 获取设备自身的配置
     *
     * @param key 配置key
     * @return 配置值
     * @see DeviceConfigKey
     */
    default <V> Mono<V> getSelfConfig(ConfigKey<V> key) {
        return getSelfConfig(key.getKey())
            .map(value -> value.as(key.getValueType()));
    }

    /**
     * 获取设备自身的多个配置
     *
     * @param keys 配置key
     * @return 配置值
     * @see DeviceConfigKey
     */
    default Mono<Values> getSelfConfigs(ConfigKey<?>... keys) {
        if (keys.length == 0) {
            return getSelfConfigs(Collections.emptySet());
        }
        if (keys.length == 1) {
            return getSelfConfigs(Collections.singleton(keys[0].getKey()));
        }
        if (keys.length == 2) {
            String first = keys[0].getKey();
            String second = keys[1].getKey();
            if (first != null && second != null && !first.equals(second)) {
                return getSelfConfigs(Set.of(first, second));
            }
        }
        if (keys.length == 3) {
            String first = keys[0].getKey();
            String second = keys[1].getKey();
            String third = keys[2].getKey();
            if (first != null && second != null && third != null
                && !first.equals(second) && !first.equals(third) && !second.equals(third)) {
                return getSelfConfigs(Set.of(first, second, third));
            }
        }
        Collection<String> names = Sets.newHashSetWithExpectedSize(keys.length);
        for (ConfigKey<?> key : keys) {
            names.add(key.getKey());
        }
        return getSelfConfigs(names);
    }

    /**
     * @return 是否在线
     */
    default Mono<Boolean> isOnline() {
        return checkState()
            .map(state -> state.equals(DeviceState.online))
            .defaultIfEmpty(false);
    }

    /**
     * 设置设备离线
     *
     * @see DeviceState#offline
     */
    Mono<Boolean> offline();

    /** 仅在当前会话仍匹配时离线；旧实现不声明连续状态或原子关闭保证。 */
    default Mono<Boolean> offline(String serverId, String sessionId) {
        return offline();
    }

    /** 会话 ID 被重新使用时，连接时间仍能区分已经接管的新会话。 */
    default Mono<Boolean> offline(String serverId, String sessionId, long sessionTime) {
        return offline(serverId, sessionId);
    }

    /** 仅关闭本次取得的连接代次。 */
    default Mono<Boolean> offline(DeviceStateSnapshot ownerSnapshot) {
        return offline(ownerSnapshot.getConnectionServerId(), ownerSnapshot.getSessionId(), ownerSnapshot.getSessionTimestamp());
    }

    /**
     * 断开设备连接
     *
     * @return 断开结果
     */
    Mono<Boolean> disconnect();

    /**
     * 进行授权
     *
     * @param request 授权请求
     * @return 授权结果
     * @see MqttAuthenticationRequest
     */
    Mono<AuthenticationResponse> authenticate(AuthenticationRequest request);

    /**
     * @return 获取设备的元数据
     */
    Mono<DeviceMetadata> getMetadata();

    /**
     * @return 获取此设备使用的协议支持
     */
    Mono<ProtocolSupport> getProtocol();

    /**
     * @return 消息发送器, 用于发送消息给设备
     */
    DeviceMessageSender messageSender();

    /**
     * 设置当前设备的独立物模型,如果没有设置,这使用产品的物模型配置
     *
     * @param metadata 物模型
     */
    Mono<Boolean> updateMetadata(String metadata);

    /**
     * 重置当前设备的独立物模型,重置后将以产品的为准.
     *
     * @return void
     * @since 1.1.6
     */
    Mono<Void> resetMetadata();

    /**
     * @return 获取设备对应的产品操作接口
     */
    Mono<DeviceProductOperator> getProduct();

    /**
     * 获取父设备，如果没有父设备则返回empty.
     *
     * @return 父设备
     * @since 1.3
     */
    default Mono<DeviceOperator> getParentDevice() {
        return Mono.empty();
    }

    @Override
    default Mono<DeviceProductOperator> getTemplate() {
        return getProduct();
    }

    default Mono<Credential> getCredential(Identity identity,
                                           CredentialType credentialType){
        return Mono.empty();
    }
}
