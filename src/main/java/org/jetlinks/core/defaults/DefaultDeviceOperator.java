package org.jetlinks.core.defaults;

import com.alibaba.fastjson.JSONObject;
import lombok.Getter;
import lombok.Setter;
import lombok.extern.slf4j.Slf4j;
import org.hswebframework.web.i18n.LocaleUtils;
import org.jetlinks.core.ProtocolSupport;
import org.jetlinks.core.ProtocolSupports;
import org.jetlinks.core.Value;
import org.jetlinks.core.Values;
import org.jetlinks.core.config.ConfigKey;
import org.jetlinks.core.config.ConfigStorage;
import org.jetlinks.core.config.ConfigStorageManager;
import org.jetlinks.core.config.StorageConfigurable;
import org.jetlinks.core.device.*;
import org.jetlinks.core.enums.ErrorCode;
import org.jetlinks.core.exception.DeviceOperationException;
import org.jetlinks.core.exception.ProductNotActivatedException;
import org.jetlinks.core.message.*;
import org.jetlinks.core.message.interceptor.DeviceMessageSenderInterceptor;
import org.jetlinks.core.message.state.DeviceStateCheckMessage;
import org.jetlinks.core.message.state.DeviceStateCheckMessageReply;
import org.jetlinks.core.metadata.CompositeDeviceMetadata;
import org.jetlinks.core.metadata.DeviceMetadata;
import org.jetlinks.core.metadata.SimpleDeviceMetadata;
import org.jetlinks.core.principal.Credential;
import org.jetlinks.core.principal.CredentialType;
import org.jetlinks.core.principal.Identity;
import org.jetlinks.core.things.ThingMetadata;
import org.jetlinks.core.things.ThingRpcSupport;
import org.jetlinks.core.things.ThingRpcSupportChain;
import org.jetlinks.core.utils.IdUtils;
import org.jetlinks.core.utils.Reactors;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Mono;

import java.util.*;

import static org.jetlinks.core.device.DeviceConfigKey.*;

@Slf4j
public class DefaultDeviceOperator implements DeviceOperator, StorageConfigurable, MonoVersionedMetadata.Loader<Long, DeviceMetadata> {
    public static final DeviceStateChecker DEFAULT_STATE_CHECKER = device -> checkState0(((DefaultDeviceOperator) device));

    private static final ConfigKey<Long> lastMetadataTimeKey = ConfigKey.of("lst_metadata_time", "最后物模型更新时间", Long.class);
    private static final ConfigKey<Byte> stateKey = ConfigKey.of("state", "状态", Byte.class);
    private static final ConfigKey<Long> onlineTimeKey = ConfigKey.of("onlineTime", "上线时间", Long.class);
    private static final ConfigKey<Long> offlineTimeKey = ConfigKey.of("offlineTime", "离线时间", Long.class);
    public static final String STATE_SNAPSHOT = "deviceStateSnapshot";

    static final List<String> productIdAndVersionKey = Arrays.asList(productId.getKey(), productVersion.getKey());

    private static final DeviceMetadata NON_METADATA = new SimpleDeviceMetadata();
    private static final MetadataState EMPTY_METADATA_STATE = new MetadataState(-1, null);

    private static final boolean FORCE_CHECK_STATE_PARENT = Boolean
        .getBoolean("jetlinks.device.force-check-state-from-parent");

    @Getter
    private final String id;

    private final DeviceOperationBroker handler;

    private final DeviceRegistry registry;

    private final DeviceMessageSender messageSender;

    private final Mono<ConfigStorage> storageMono;

    private final Mono<ProtocolSupport> protocolSupportMono;

    private final Mono<DeviceMetadata> metadataMono;

    private final DeviceStateChecker stateChecker;

    private final Mono<DeviceProductOperator> parent;

    private volatile MetadataState metadataState = EMPTY_METADATA_STATE;

    @Setter
    private DevicePrincipalManager principalManager;

    @Setter
    private ThingRpcSupportChain rpcChain;


    public DefaultDeviceOperator(String id,
                                 ProtocolSupports supports,
                                 ConfigStorageManager storageManager,
                                 DeviceOperationBroker handler,
                                 DeviceRegistry registry) {
        this(id, supports, storageManager, handler, registry, DeviceMessageSenderInterceptor.DO_NOTING);

    }

    public DefaultDeviceOperator(String id,
                                 ProtocolSupports supports,
                                 ConfigStorageManager storageManager,
                                 DeviceOperationBroker handler,
                                 DeviceRegistry registry,
                                 DeviceMessageSenderInterceptor interceptor) {
        this(id, supports, storageManager, handler, registry, interceptor, DEFAULT_STATE_CHECKER);
    }

    public DefaultDeviceOperator(String id,
                                 ProtocolSupports supports,
                                 ConfigStorageManager storageManager,
                                 DeviceOperationBroker handler,
                                 DeviceRegistry registry,
                                 DeviceMessageSenderInterceptor interceptor,
                                 DeviceStateChecker deviceStateChecker) {
        this.id = id;
        this.registry = registry;
        this.handler = handler;
        this.messageSender = new DefaultDeviceMessageSender(handler, this, registry, interceptor);
        this.storageMono = storageManager.getStorage("device:" + id);
        this.parent = MonoDeviceProduct.create(
            getReactiveStorage(),
            registry,
            productIdAndVersionKey,
            productId.getKey(),
            productVersion.getKey()
        );
        //支持设备自定义协议
        this.protocolSupportMono = MonoProtocolSupport.create(
            getReactiveStorage(),
            supports,
            protocol.getKey(),
            parent
        );

        this.stateChecker = deviceStateChecker;

        this.metadataMono = Mono
            .zip(productMetadata(),
                 selfMetadata(),
                 (product, self) -> {
                     if (self == NON_METADATA) {
                         return product;
                     }
                     //组合产品和设备的物模型
                     return new CompositeDeviceMetadata(product, self);
                 });
    }

    private Mono<DeviceMetadata> selfMetadata() {
        return MonoVersionedMetadata.create(
            getSelfConfig(lastMetadataTimeKey.getKey()),
            this,
            NON_METADATA
        );
    }

    @Override
    public Long convertVersion(Object value) {
        return ((Value) value).as(Long.class);
    }

    @Override
    public Object currentSnapshot() {
        return metadataState;
    }

    @Override
    public DeviceMetadata getCached(Object snapshot) {
        return ((MetadataState) snapshot).metadata;
    }

    @Override
    public DeviceMetadata getCached() {
        return metadataState.metadata;
    }

    @Override
    public boolean isSnapshotValid(Long time, Object snapshot) {
        return time.equals(((MetadataState) snapshot).time);
    }

    @Override
    public boolean isValid(Long time, DeviceMetadata cached) {
        MetadataState state = metadataState;
        return cached == state.metadata && time.equals(state.time);
    }

    @Override
    public Mono<DeviceMetadata> load(Long time) {
        return loadSelfMetadata(time);
    }

    private Mono<DeviceMetadata> loadSelfMetadata(Long metadataTime) {
        return Mono
            .zip(getSelfConfig(metadata), protocolSupportMono)
            .flatMap(tp2 -> tp2
                .getT2()
                .getMetadataCodec()
                .decode(tp2.getT1())
                .doOnNext(metadata -> {
                    metadataState = new MetadataState(metadataTime, metadata);
                }));
    }


    private Mono<DeviceMetadata> productMetadata() {
        return this
            .getParent()
            .switchIfEmpty(Mono.defer(this::onProductNonexistent))
            .flatMap(DeviceProductOperator::getMetadata);
    }

    private Mono<DeviceProductOperator> onProductNonexistent() {
        return getReactiveStorage()
            .flatMap(store -> store.getConfig(productId.getKey()))
            .map(Value::asString)
            .flatMap(productId -> Mono.error(new ProductNotActivatedException(productId)));
    }

    @Override
    public Mono<ConfigStorage> getReactiveStorage() {
        return storageMono;
    }

    @Override
    public String getDeviceId() {
        return id;
    }

    @Override
    public Mono<String> getConnectionServerId() {
        return getStateSnapshot().flatMap(snapshot -> Mono.justOrEmpty(snapshot.getConnectionServerId()));
    }

    @Override
    public Mono<String> getSessionId() {
        return getStateSnapshot().flatMap(snapshot -> Mono.justOrEmpty(snapshot.getSessionId()));
    }

    @Override
    public Mono<String> getAddress() {
        return getSelfConfig("address")
            .map(Value::asString);
    }

    @Override
    public Mono<Void> setAddress(String address) {
        return setConfig("address", address).then();
    }

    @Override
    public Mono<Boolean> putState(byte state) {
        return updateState(state, Collections.emptyMap(), -1, null, null, null, -1)
            .map(snapshot -> snapshot.getState() == state);
    }

    @Override
    public Mono<DeviceStateSnapshot> getStateSnapshot() {
        return storageMono.flatMap(storage -> storage.supportsAtomicStateLifecycle()
            ? readState(storage) : legacyState(storage));
    }

    private Mono<DeviceStateSnapshot> readState(ConfigStorage storage) {
        return storage.getConfig(STATE_SNAPSHOT).map(value -> JSONObject.parseObject(value.asString(), DeviceStateSnapshot.class))
            .switchIfEmpty(Mono.defer(() -> legacyState(storage)));
    }

    private Mono<DeviceStateSnapshot> legacyState(ConfigStorage storage) {
        return storage.getConfigs(Arrays.asList("state", connectionServerId.getKey(), sessionId.getKey()))
            .map(values -> new DeviceStateSnapshot(values.getValue("state").map(value -> value.as(Byte.class)).orElse(DeviceState.unknown),
                null, 0, 0, values.getValue(connectionServerId).orElse(null), values.getValue(sessionId).orElse(null)));
    }

    private Mono<DeviceStateSnapshot> updateState(byte state, Map<String, Object> changes, long newPeriod,
                                                  Long expectedRevision, String expectedServer, String expectedSession, long expectedSessionTime) {
        return storageMono.flatMap(storage -> storage.supportsAtomicStateLifecycle()
            ? updateState(storage, state, changes, newPeriod, expectedRevision, expectedServer, expectedSession, expectedSessionTime)
            : legacyState(storage).flatMap(previous -> {
                if (!matches(previous, expectedRevision, expectedServer, expectedSession, -1)) return Mono.just(previous);
                Map<String, Object> legacy = new HashMap<>(changes);
                legacy.put("state", state);
                if (state == DeviceState.online) legacy.put("onlineTime", newPeriod > 0 ? newPeriod : System.currentTimeMillis());
                if (state == DeviceState.offline) legacy.put("offlineTime", System.currentTimeMillis());
                return storage.setConfigs(legacy).then(legacyState(storage));
            }));
    }

    private static boolean matches(DeviceStateSnapshot previous, Long revision, String server, String session, long sessionTime) {
        return (revision == null || revision == previous.getRevision())
            && (server == null || Objects.equals(server, previous.getConnectionServerId()))
            && (session == null || Objects.equals(session, previous.getSessionId()))
            && (sessionTime < 0 || sessionTime == previous.getSessionTimestamp());
    }

    private Mono<DeviceStateSnapshot> updateState(ConfigStorage storage, byte state, Map<String, Object> changes,
                                                  long newPeriod, Long expectedRevision, String expectedServer, String expectedSession, long expectedSessionTime) {
        return updateState(storage, state, changes, newPeriod, expectedRevision, expectedServer, expectedSession,
            expectedSessionTime, null, false);
    }

    private static boolean sameOwner(DeviceStateSnapshot actual, DeviceStateSnapshot expected) {
        return actual.getSessionRevision() == expected.getSessionRevision()
            && Objects.equals(actual.getConnectionServerId(), expected.getConnectionServerId())
            && Objects.equals(actual.getSessionId(), expected.getSessionId())
            && actual.getSessionTimestamp() == expected.getSessionTimestamp();
    }

    private static boolean canClaim(DeviceStateSnapshot actual, DeviceStateSnapshot expected) {
        if (actual.getSessionRevision() != expected.getSessionRevision()) return false;
        if (actual.getState() == DeviceState.noActive)
            return expected.getState() == DeviceState.noActive && actual.getRevision() == expected.getRevision();
        // 同一前任的普通确认或真实离线不产生新的连接所有者。
        return sameOwner(actual, expected) || actual.getState() == DeviceState.offline;
    }

    @Override
    public Mono<DeviceStateSnapshot> claimSession(String server, String session, String address,
                                                  long onlineTime, long sessionTime, DeviceStateSnapshot expected) {
        return storageMono.flatMap(storage -> {
            if (!storage.supportsAtomicStateLifecycle())
                return DeviceOperator.super.claimSession(server, session, address, onlineTime, sessionTime, expected);
            Map<String, Object> changes = new HashMap<>();
            changes.put(connectionServerId.getKey(), server);
            changes.put(sessionId.getKey(), session);
            changes.put("stateSessionTime", sessionTime);
            if (address != null) changes.put("address", address);
            return updateState(storage, DeviceState.online, changes, onlineTime, null, null, null, -1, expected, true);
        });
    }

    @Override
    public Mono<Boolean> confirmSession(DeviceStateSnapshot owner) {
        return storageMono.flatMap(storage -> storage.supportsAtomicStateLifecycle()
            ? updateState(storage, DeviceState.online, Collections.emptyMap(), -1, null, null, null, -1, owner, false)
                .map(accepted -> true).defaultIfEmpty(false)
            : DeviceOperator.super.confirmSession(owner));
    }

    @Override
    public Mono<Boolean> offline(DeviceStateSnapshot owner) {
        return storageMono.flatMap(storage -> storage.supportsAtomicStateLifecycle()
            ? updateState(storage, DeviceState.offline, Collections.emptyMap(), -1, null, null, null, -1, owner, false)
                .map(accepted -> true).defaultIfEmpty(false)
            : DeviceOperator.super.offline(owner));
    }

    private Mono<DeviceStateSnapshot> updateState(ConfigStorage storage, byte state, Map<String, Object> changes,
                                                  long newPeriod, Long expectedRevision, String expectedServer, String expectedSession,
                                                  long expectedSessionTime, DeviceStateSnapshot owner, boolean claim) {
        return Mono.defer(() -> storage.getConfig(STATE_SNAPSHOT).map(Value::asString).defaultIfEmpty("")
            .flatMap(raw -> (raw.isEmpty() ? legacyState(storage)
                : Mono.just(JSONObject.parseObject(raw, DeviceStateSnapshot.class))).flatMap(previous -> {
                if (owner != null && !(claim ? canClaim(previous, owner)
                    : owner.getSessionRevision() > 0 && sameOwner(previous, owner))) return Mono.empty();
                if (!matches(previous, expectedRevision, expectedServer, expectedSession, expectedSessionTime)) return Mono.just(previous);
                long now = System.currentTimeMillis();
                String server = changes.containsKey(connectionServerId.getKey())
                    ? String.valueOf(changes.get(connectionServerId.getKey())) : previous.getConnectionServerId();
                String session = changes.containsKey(sessionId.getKey())
                    ? String.valueOf(changes.get(sessionId.getKey())) : previous.getSessionId();
                long sessionTime = changes.get("stateSessionTime") instanceof Number
                    ? ((Number) changes.get("stateSessionTime")).longValue() : previous.getSessionTimestamp();
                boolean sameSession = Objects.equals(server, previous.getConnectionServerId())
                    && Objects.equals(session, previous.getSessionId());
                boolean changed = state != previous.getState();
                boolean newSession = claim || state == DeviceState.online && (!sameSession
                    || changes.containsKey("stateSessionTime") && sessionTime != previous.getSessionTimestamp());
                Long since = changed ? Long.valueOf(now) : previous.getValueSince();
                boolean knownPeriod = newPeriod > 0 && newPeriod <= now && (changed || newSession);
                if (knownPeriod) since = newPeriod;
                if (state == DeviceState.unknown || state == DeviceState.timeout) since = null;
                DeviceStateSnapshot next = new DeviceStateSnapshot(state, since, now,
                    Math.addExact(previous.getRevision(), 1), server, session, sessionTime, previous.getSessionRevision());
                if (newSession || state == DeviceState.noActive) next.setSessionRevision(next.getRevision());
                Map<String, Object> updates = new HashMap<>(changes);
                updates.put("state", state);
                if (state == DeviceState.offline || state == DeviceState.noActive) {
                    next.setConnectionServerId("");
                    next.setSessionId("");
                    updates.put(connectionServerId.getKey(), "");
                    updates.put(sessionId.getKey(), "");
                }
                updates.put(STATE_SNAPSHOT, JSONObject.toJSONString(next));
                if ((state != previous.getState() || knownPeriod) && since != null) {
                    if (state == DeviceState.online) updates.put("onlineTime", since);
                    if (state == DeviceState.offline) updates.put("offlineTime", since);
                }
                return storage.compareAndSet(STATE_SNAPSHOT, raw.isEmpty() ? null : raw, updates)
                    .flatMap(accepted -> accepted ? Mono.just(next)
                        : updateState(storage, state, changes, newPeriod, expectedRevision, expectedServer, expectedSession,
                            expectedSessionTime, owner, claim));
            })));
    }

    private final static List<String> stateCacheKeys = Arrays
        .asList(stateKey.getKey(),
                parentGatewayId.getKey(),
                selfManageState.getKey(),
                connectionServerId.getKey());

    @Override
    public Mono<Byte> getState() {
        return getStateSnapshot().map(DeviceStateSnapshot::getState);
//        return this
//                .getSelfConfigs(stateCacheKeys)
//                .flatMap(values -> {
//                    //缓存中的状态
//                    Byte state = values
//                            .getValue("state")
//                            .map(val -> val.as(Byte.class))
//                            .orElse(DeviceState.unknown);
//                    //是否为状态自管理,通常是子设备设置此配置
//                    boolean isSelfManageState = values
//                            .getValue(selfManageState)
//                            .orElse(false);
//
//                    String server = values
//                            .getValue(connectionServerId)
//                            .orElse(null);
//
//                    //已经连接到服务器,则直接返回状态
//                    if (StringUtils.hasText(server)) {
//                        return Mono.just(state);
//                    }
//                    //网关ID
//                    String parentGatewayId = values
//                            .getValue(DeviceConfigKey.parentGatewayId)
//                            .orElse(null);
//                    //存在循环依赖时直接返回
//                    if (getDeviceId().equals(parentGatewayId)) {
//                        log.warn(LocaleUtils.resolveMessage("validation.parent_id_and_id_can_not_be_same", parentGatewayId));
//                        return Mono.just(state);
//                    }
//                    //如果是自状态管理则返回缓存中的状态?
//                    if (isSelfManageState) {
//                        return Mono.just(state);
//                    }
//                    //获取网关设备状态
//                    if (StringUtils.hasText(parentGatewayId)) {
//                        return registry
//                                .getDevice(parentGatewayId)
//                                .flatMap(DeviceOperator::getState);
//                    }
//                    return Mono.just(state);
//                })
//                .defaultIfEmpty(DeviceState.unknown);
    }

    private Mono<Byte> doCheckState() {
        return Mono
            .defer(() -> this
                .getSelfConfigs(stateCacheKeys)
                .flatMap(values -> {

                    //当前设备连接到的服务器
                    String server = values
                        .getValue(connectionServerId)
                        .orElse(null);

                    //设备缓存的状态
                    Byte state = values
                        .getValue(stateKey)
                        .orElse(DeviceState.unknown);

                    Mono<Byte> checker = handler
                        .getDeviceState(server, Collections.singletonList(id))
                        .map(DeviceStateInfo::getState)
                        .singleOrEmpty()
                        .defaultIfEmpty(state);

                    //当前缓存中没有server信息?
                    if (!StringUtils.hasText(server)) {
                        //网关设备ID
                        String parentGatewayId = values
                            .getValue(DeviceConfigKey.parentGatewayId)
                            .orElse(null);

                        if (getDeviceId().equals(parentGatewayId)) {
                            log.warn(LocaleUtils.resolveMessage("validation.parent_id_and_id_can_not_be_same", parentGatewayId));
                            return checker;
                        }
                        boolean isSelfManageState = values.getValue(selfManageState).orElse(false);
                        //如果关联了上级网关设备则尝试给网关设备发送指令进行检查
                        if (StringUtils.hasText(parentGatewayId) && isSelfManageState) {
                            return registry
                                .getDevice(parentGatewayId)
                                // 尝试过滤掉离线的网关设备
                                .filterWhen(parent -> FORCE_CHECK_STATE_PARENT
                                    ? Reactors.ALWAYS_TRUE
                                    : parent.isOnline())
                                // 发送指令给网关设备获取真实状态
                                .flatMap(parent -> checkStateFromParent(parent, checker))
                                .switchIfEmpty(checker);
                        }
                    }

                    return checker;
                }));
    }

    private Mono<Byte> checkStateFromParent(DeviceOperator parentDevice, Mono<Byte> defaultState) {
        // 发送状态检查指令给父设备获取真实状态
        return parentDevice
            .messageSender()
            .<ChildDeviceMessageReply>
                send(ChildDeviceMessage
                         .create(parentDevice.getDeviceId(), DeviceStateCheckMessage.create(getDeviceId()))
                         .addHeader(Headers.timeout, 5000L))
            .singleOrEmpty()
            .map(msg -> {
                if (msg.getChildDeviceMessage() instanceof DeviceStateCheckMessageReply) {
                    return ((DeviceStateCheckMessageReply) msg.getChildDeviceMessage())
                        .getState();
                }
                log.warn("State check return error {}", msg);
                // 网关设备在线,只是返回了错误的消息,所以也认为网关设备在线
                return DeviceState.online;
            })
            .onErrorResume(err -> {
                if (err instanceof DeviceOperationException) {
                    ErrorCode code = ((DeviceOperationException) err).getCode();
                    if (code == ErrorCode.CLIENT_OFFLINE) {
                        // 父设备已经离线了
                        return Mono.just(DeviceState.offline);
                    } else if (code == ErrorCode.UNSUPPORTED_MESSAGE) {
                        // 不支持的消息，则认为父设备是在线的，只是协议包不支持处理。
                        return Mono.just(DeviceState.online);
                    }
                }
                //发送返回错误,但是配置了状态自管理,直接返回原始状态
                return defaultState;
            });
    }

    @Override
    public Mono<Byte> checkState() {
        return getStateSnapshot().flatMap(previous -> stateChecker
                    .checkState(this)
                    .switchIfEmpty(Mono.defer(() -> DEFAULT_STATE_CHECKER.checkState(this)))
                    .defaultIfEmpty(DeviceState.online)
                    .flatMap(newer -> updateState(newer, Collections.emptyMap(), -1, previous.getRevision(), null, null, -1))
                    .map(DeviceStateSnapshot::getState))
            .doOnError(err -> log.warn("check device [{}] state error", getDeviceId(), err));
    }

    @Override
    public Mono<Long> getOnlineTime() {
        return this
            .getSelfConfig(onlineTimeKey)
            .switchIfEmpty(Mono.defer(() -> this
                .getSelfConfig(parentGatewayId)
                .flatMap(registry::getDevice)
                .flatMap(DeviceOperator::getOnlineTime)));
    }

    @Override
    public Mono<Long> getOfflineTime() {
        return this
            .getSelfConfig(offlineTimeKey)
            .switchIfEmpty(Mono.defer(() -> this
                .getSelfConfig(parentGatewayId)
                .flatMap(registry::getDevice)
                .flatMap(DeviceOperator::getOfflineTime)));
    }

    @Override
    public Mono<Boolean> offline() {
        return offline(null, null);
    }

    @Override
    public Mono<Boolean> offline(String server, String session) {
        return offline(server, session, -1);
    }

    @Override
    public Mono<Boolean> offline(String server, String session, long sessionTime) {
        Map<String, Object> changes = new HashMap<>();
        changes.put(connectionServerId.getKey(), "");
        changes.put(sessionId.getKey(), "");
        return updateState(DeviceState.offline, changes, -1, null, server, session, sessionTime)
            .map(snapshot -> snapshot.getState() == DeviceState.offline)
            .doOnError(err -> log.error("offline device error", err));
    }

    @Override
    public Mono<Boolean> online(String serverId, String sessionId, String address) {
        return online(serverId, sessionId, address, -1);
    }

    @Override
    public Mono<Boolean> online(String serverId, String address, long onlineTime) {
        return online(serverId, null, address, onlineTime);
    }

    @Override
    public Mono<Boolean> online(String serverId, String session, String address, long onlineTime) {
        return online(serverId, session, address, onlineTime, 0);
    }

    @Override
    public Mono<Boolean> online(String serverId, String session, String address, long onlineTime, long sessionTime) {
        Map<String, Object> configs = new HashMap<>();
        configs.put(connectionServerId.getKey(), serverId);
        if (session != null) configs.put(sessionId.getKey(), session);
        if (sessionTime > 0) configs.put("stateSessionTime", sessionTime);
        if (address != null) configs.put("address", address);
        return updateState(DeviceState.online, configs, onlineTime, null, null, null, -1)
            .map(snapshot -> snapshot.getState() == DeviceState.online
                && Objects.equals(serverId, snapshot.getConnectionServerId())
                && (session == null || Objects.equals(session, snapshot.getSessionId())))
            .doOnError(err -> log.error("online device error", err));
    }

    @Override
    public Mono<Value> getSelfConfig(String key) {
        return getConfig(key, false);
    }

    @Override
    public <V> Mono<V> getSelfConfig(ConfigKey<V> key) {
        return getConfig(key, false);
    }

    @Override
    public Mono<Values> getSelfConfigs(Collection<String> keys) {
        return getConfigs(keys, false);
    }


    @Override
    public Mono<Boolean> disconnect() {
        DisconnectDeviceMessage disconnect = new DisconnectDeviceMessage();
        disconnect.setDeviceId(getDeviceId());
        disconnect.setMessageId(IdUtils.newUUID());
        return messageSender()
            .send(Mono.just(disconnect))
            .next()
            .map(DeviceMessageReply::isSuccess);
    }

    @Override
    public Mono<AuthenticationResponse> authenticate(AuthenticationRequest request) {
        return getProtocol()
            .flatMap(protocolSupport -> protocolSupport.authenticate(request, this));
    }

    @Override
    public Mono<DeviceMetadata> getMetadata() {
        return metadataMono;
    }


    @Override
    public Mono<DeviceProductOperator> getParent() {
        return parent;
    }

    @Override
    public Mono<ProtocolSupport> getProtocol() {
        return protocolSupportMono;
    }

    @Override
    public Mono<DeviceProductOperator> getProduct() {
        return getParent();
    }

    @Override
    public DeviceMessageSender messageSender() {
        return messageSender;
    }

    @Override
    public Mono<Boolean> updateMetadata(String metadata) {
        Map<String, Object> configs = new HashMap<>();
        configs.put(DeviceConfigKey.metadata.getKey(), metadata);
        return setConfigs(configs);
    }

    @Override
    public Mono<Void> resetMetadata() {
        metadataState = EMPTY_METADATA_STATE;
        return removeConfigs(metadata, lastMetadataTimeKey)
            .then(this.getProtocol()
                      .flatMap(support -> support.onDeviceMetadataChanged(this))
            );
    }


    @Override
    public Mono<Boolean> updateMetadata(ThingMetadata metadata) {
        if (metadata instanceof DeviceMetadata) {
            return getProtocol()
                .flatMap(protocol -> protocol.getMetadataCodec().encode((DeviceMetadata) metadata))
                .flatMap(this::updateMetadata);
        }
        // FIXME: 2021/11/3
        return Mono.just(false);
    }

    @Override
    public Mono<Boolean> setConfigs(Map<String, Object> conf) {
        Map<String, Object> configs = new HashMap<>(conf);
        if (conf.containsKey(metadata.getKey())) {
            long metadataTime = System.currentTimeMillis();
            configs.put(lastMetadataTimeKey.getKey(), metadataTime);

            return saveConfigs(configs)
                .doOnNext(suc -> {
                    metadataState = new MetadataState(metadataTime, null);
                })
                .then(this.getProtocol()
                          .flatMap(support -> support.onDeviceMetadataChanged(this))
                )
                .thenReturn(true);
        }
        return saveConfigs(configs);
    }

    private Mono<Boolean> saveConfigs(Map<String, Object> configs) {
        if (!configs.containsKey("state")) return StorageConfigurable.super.setConfigs(configs);
        byte state = Value.simple(configs.get("state")).as(Byte.class);
        Map<String, Object> changes = new HashMap<>(configs);
        changes.remove("state");
        return updateState(state, changes, -1, null, null, null, -1).thenReturn(true);
    }

    @Override
    public Mono<Boolean> setConfig(String key, Object value) {
        return "state".equals(key) ? putState(Value.simple(value).as(Byte.class))
            : StorageConfigurable.super.setConfig(key, value);
    }

    private static Mono<Byte> checkState0(DefaultDeviceOperator operator) {
        return operator
            .getProtocol()
            .flatMap(ProtocolSupport::getStateChecker) //协议自定义了状态检查逻辑
            .flatMap(deviceStateChecker -> deviceStateChecker.checkState(operator))
            .switchIfEmpty(operator.doCheckState()) //默认的检查
            ;
    }

    @Override
    public Mono<DeviceOperator> getParentDevice() {
        return this
            .getSelfConfig(parentGatewayId)
            .flatMap(registry::getDevice);
    }


    @Override
    public Mono<Credential> getCredential(Identity identity, CredentialType credentialType) {
        if (principalManager == null) {
            return Mono.empty();
        }
        return principalManager
            .getDeviceCredential(id, identity, credentialType);
    }

    @Override
    public ThingRpcSupport rpc() {
        return (msg) -> this
            .getProtocol()
            .flatMapMany(support -> {
                //默认使用sender发送
                ThingRpcSupport temp = (m) -> messageSender.send(convertToDeviceMessage(msg));
                //自定义
                ThingRpcSupportChain chain = support.getRpcChain();
                if (chain != null) {
                    ThingRpcSupport ftemp = temp;
                    temp = m -> chain.call(m, ftemp);
                }

                //全局
                if (rpcChain != null) {
                    ThingRpcSupport ftemp = temp;
                    temp = m -> rpcChain.call(msg, ftemp);
                }
                //执行
                return temp.call(msg);
            });

    }

    private DeviceMessage convertToDeviceMessage(ThingMessage message) {
        if (message instanceof DeviceMessage) {
            return ((DeviceMessage) message);
        }
        //将非DeviceMessage转为DeviceMessage

        JSONObject msg = message.toJson();
        msg.remove("thingId");
        msg.remove("thingType");
        msg.put("deviceId", message.getThingId());
        return MessageType
            .convertMessage(msg)
            .filter(DeviceMessage.class::isInstance)
            .map(DeviceMessage.class::cast)
            .orElseThrow(() -> new UnsupportedOperationException("unsupported message type " + message.getMessageType()));
    }

    private static final class MetadataState {
        private final long time;
        private final DeviceMetadata metadata;

        private MetadataState(long time, DeviceMetadata metadata) {
            this.time = time;
            this.metadata = metadata;
        }
    }
}
