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
import org.jetlinks.core.utils.json.ObjectMappers;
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
        return getSelfConfig(connectionServerId.getKey())
            .map(Value::asString);
    }

    @Override
    public Mono<String> getSessionId() {
        return getSelfConfig(sessionId.getKey())
            .map(Value::asString);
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
        return setConfig("state", state);
    }

    @Override
    public Mono<DeviceStateSnapshot> getStateSnapshot() {
        return storageMono.flatMap(storage -> storage.supportsAtomicUpdates()
            ? storage.getConfig(STATE_SNAPSHOT)
                .map(value -> ObjectMappers.parseJson(value.asString(), DeviceStateSnapshot.class))
                .switchIfEmpty(Mono.defer(() -> legacyState(storage)))
            : legacyState(storage));
    }

    private Mono<DeviceStateSnapshot> legacyState(ConfigStorage storage) {
        return storage.getConfig("state").map(value -> value.as(Byte.class))
            .defaultIfEmpty(DeviceState.unknown)
            .map(state -> new DeviceStateSnapshot(state, null, 0, 0));
    }

    private static final String CONNECTION_CLAIM = "deviceConnectionClaim";
    private static final List<String> CONNECTION_FIELDS = Arrays.asList(STATE_SNAPSHOT, CONNECTION_CLAIM,
        connectionServerId.getKey(), sessionId.getKey(), "state");

    @Override
    public Mono<DeviceConnectionClaim> getConnectionClaim() {
        return storageMono.flatMap(storage -> storage.getConfig(CONNECTION_CLAIM))
            .map(value -> ObjectMappers.parseJson(value.asString(), DeviceConnectionClaim.class));
    }

    @Override
    public Mono<DeviceConnectionClaim> claimConnection(String expectedServerId, String expectedSessionId, DeviceConnectionClaim claim) {
        return Mono.defer(() -> {
            if (claim == null || !StringUtils.hasText(claim.getServerId()) || !StringUtils.hasText(claim.getToken())
                || !StringUtils.hasText(claim.getSessionId()) || claim.getExpiresAt() <= 0) {
                return Mono.error(() -> new IllegalArgumentException("connection claim parameters are invalid"));
            }
            String serialized = ObjectMappers.toJsonString(claim);
            return storageMono.flatMap(storage -> storage.getConfigs(CONNECTION_FIELDS).flatMap(values -> {
                if (values.getValue("state").map(v -> v.as(Byte.class)).orElse(DeviceState.unknown) == DeviceState.noActive
                    || !Objects.equals(values.getString(connectionServerId.getKey(), ""), expectedServerId == null ? "" : expectedServerId)
                    || !Objects.equals(values.getString(sessionId.getKey(), ""), expectedSessionId == null ? "" : expectedSessionId)) return Mono.empty();
                DeviceConnectionClaim previous = values.getValue(CONNECTION_CLAIM)
                    .map(v -> ObjectMappers.parseJson(v.asString(), DeviceConnectionClaim.class)).orElse(null);
                // 声明不单独设置 TTL；缓存丢失不能撤销已绑定的平台发布权。替换与旧发布在同一记录上竞争。
                if (previous != null && previous.getExpiresAt() > System.currentTimeMillis()) return Mono.empty();
                Map<String,Object> updates = new HashMap<>();
                updates.put(CONNECTION_CLAIM, serialized);
                return updateConnection(storage, values, updates, previous == null ? 0 : previous.getExpiresAt(), claim.getExpiresAt(), null)
                    .map(ignored -> ObjectMappers.parseJson(serialized, DeviceConnectionClaim.class));
            }));
        });
    }

    @Override
    public Mono<DeviceStateSnapshot> publishConnection(DeviceConnectionClaim claim, String address, long onlineTime) {
        return Mono.defer(() -> storageMono.flatMap(storage -> storage.getConfigs(CONNECTION_FIELDS).flatMap(values -> {
            String reserved = values.getString(CONNECTION_CLAIM, "");
            boolean initial = !reserved.isEmpty();
            if (claim == null || (initial ? !reserved.equals(ObjectMappers.toJsonString(claim))
                : !Objects.equals(values.getString(connectionServerId.getKey(), ""), claim.getServerId())
                    || !Objects.equals(values.getString(sessionId.getKey(), ""), claim.getSessionId()))) return Mono.empty();
            if (values.getValue("state").map(v -> v.as(Byte.class)).orElse(DeviceState.unknown) == DeviceState.noActive) return Mono.empty();
            Map<String,Object> updates = new HashMap<>();
            updates.put(CONNECTION_CLAIM, null);
            updates.put(connectionServerId.getKey(), claim.getServerId());
            updates.put(sessionId.getKey(), claim.getSessionId());
            updates.put("state", DeviceState.online);
            if (address != null) updates.put("address", address);
            if (onlineTime > 0) updates.put("onlineTime", onlineTime);
            return updateConnection(storage, values, updates, 0, initial ? claim.getExpiresAt() : 0, onlineTime > 0 ? onlineTime : null);
        })));
    }

    @Override
    public Mono<DeviceStateSnapshot> unpublishConnection(String serverId, String id) {
        return Mono.defer(() -> storageMono.flatMap(storage -> storage.getConfigs(CONNECTION_FIELDS).flatMap(values -> {
            if (!StringUtils.hasText(serverId) || !StringUtils.hasText(id)
                || !Objects.equals(serverId, values.getString(connectionServerId.getKey(), ""))
                || !Objects.equals(id, values.getString(sessionId.getKey(), ""))) return Mono.empty();
            if (values.getValue("state").map(v -> v.as(Byte.class)).orElse(DeviceState.unknown) == DeviceState.noActive) return Mono.empty();
            Map<String,Object> updates = new HashMap<>();
            updates.put(CONNECTION_CLAIM, null);
            updates.put(connectionServerId.getKey(), ""); updates.put(sessionId.getKey(), "");
            updates.put("state", DeviceState.offline); updates.put("offlineTime", System.currentTimeMillis());
            return updateConnection(storage, values, updates, 0, 0, null);
        })));
    }

    private Mono<DeviceStateSnapshot> updateConnection(ConfigStorage storage, Values observed, Map<String,Object> changes, long notBefore, long deadline, Long periodHint) {
        String raw = observed.getString(STATE_SNAPSHOT, "");
        byte oldState = observed.getValue("state").map(v -> v.as(Byte.class)).orElse(DeviceState.unknown);
        DeviceStateSnapshot previous = raw.isEmpty() ? new DeviceStateSnapshot(oldState, null, 0, 0)
            : ObjectMappers.parseJson(raw, DeviceStateSnapshot.class);
        byte state = changes.containsKey("state") ? Value.simple(changes.get("state")).as(Byte.class) : previous.getState();
        long now = System.currentTimeMillis();
        Long since = state == previous.getState() ? previous.getValueSince() : Long.valueOf(now);
        if (periodHint != null && periodHint <= now) since = periodHint;
        if (state == DeviceState.unknown || state == DeviceState.timeout) since = null;
        DeviceStateSnapshot next = new DeviceStateSnapshot(state, since, now, Math.addExact(previous.getRevision(), 1));
        Map<String,Object> updates = new HashMap<>(changes); updates.put(STATE_SNAPSHOT, ObjectMappers.toJsonString(next));
        Map<String,Object> expected = new HashMap<>();
        CONNECTION_FIELDS.forEach(key -> expected.put(key, observed.getAllValues().get(key)));
        // 不重试旧请求；声明、既有连接、生命周期版本与存储端时钟一次比较，消除检查后写入窗口。
        return storage.compareAndSet(expected, updates, notBefore, deadline).filter(Boolean::booleanValue).map(ignored -> next);
    }

    @Override
    public Mono<DeviceStateSnapshot> compareAndSetOnline(long expectedRevision, String serverId, String sessionId,
                                                          String address, long onlineTime) {
        return Mono.defer(() -> {
            if (expectedRevision < 0 || !StringUtils.hasText(serverId) || !StringUtils.hasText(sessionId)) {
                return Mono.error(() -> new IllegalArgumentException("conditional device online parameters are invalid"));
            }
            return storageMono.flatMap(storage -> {
                if (!storage.supportsAtomicUpdates()) {
                    return Mono.error(() -> new UnsupportedOperationException("conditional device online updates unavailable"));
                }
                Map<String, Object> updates = new HashMap<>();
                updates.put(connectionServerId.getKey(), serverId);
                updates.put(DeviceConfigKey.sessionId.getKey(), sessionId);
                updates.put(stateKey.getKey(), DeviceState.online);
                if (address != null) updates.put("address", address);
                if (onlineTime > 0) updates.put("onlineTime", onlineTime);
                // 复用生命周期事实的原子写入；expectedRevision 非空时，CAS 失败不会重新读取后重放旧上线。
                return writeState(storage, updates, expectedRevision, System.currentTimeMillis(),
                    onlineTime > 0 ? onlineTime : null);
            });
        });
    }

    @Override
    public Mono<DeviceStateSnapshot> compareAndSetState(long expectedRevision, byte state, Long valueSince) {
        return storageMono.flatMap(storage -> {
            if (!storage.supportsAtomicUpdates())
                return Mono.error(new UnsupportedOperationException("conditional device state updates unavailable"));
            Map<String, Object> updates = new HashMap<>();
            updates.put("state", state);
            if (state == DeviceState.offline) {
                updates.put(connectionServerId.getKey(), "");
                updates.put(sessionId.getKey(), "");
                updates.put("offlineTime", System.currentTimeMillis());
            }
            return writeState(storage, updates, expectedRevision, valueSince, null);
        });
    }

    private Mono<DeviceStateSnapshot> writeState(ConfigStorage storage, Map<String, Object> changes,
                                                  Long expectedRevision, Long explicitSince, Long periodHint) {
        return Mono.defer(() -> storage.getConfig(STATE_SNAPSHOT).map(Value::asString).defaultIfEmpty("")
            .flatMap(raw -> (raw.isEmpty() ? legacyState(storage)
                : Mono.just(ObjectMappers.parseJson(raw, DeviceStateSnapshot.class))).flatMap(previous -> {
                if (expectedRevision != null && previous.getRevision() != expectedRevision) return Mono.empty();
                Object value = changes.get("state");
                byte state = value == null ? DeviceState.unknown : Value.simple(value).as(Byte.class);
                long now = System.currentTimeMillis();
                Long since = state == previous.getState() ? previous.getValueSince()
                    : expectedRevision == null ? Long.valueOf(now) : explicitSince;
                if (periodHint != null && periodHint > 0 && periodHint <= now) since = periodHint;
                if (state == DeviceState.unknown || state == DeviceState.timeout) since = null;
                DeviceStateSnapshot next = new DeviceStateSnapshot(state, since, now, Math.addExact(previous.getRevision(), 1));
                Map<String, Object> updates = new HashMap<>(changes);
                updates.put(STATE_SNAPSHOT, ObjectMappers.toJsonString(next));
                return storage.compareAndSet(STATE_SNAPSHOT, raw.isEmpty() ? null : raw, updates)
                    .flatMap(accepted -> accepted ? Mono.just(next)
                        : expectedRevision == null ? writeState(storage, changes, null, null, periodHint) : Mono.empty());
            })));
    }

    private final static List<String> stateCacheKeys = Arrays
        .asList(stateKey.getKey(),
                parentGatewayId.getKey(),
                selfManageState.getKey(),
                connectionServerId.getKey());

    @Override
    public Mono<Byte> getState() {
        return this
            .getSelfConfig(stateKey)
            .defaultIfEmpty(DeviceState.unknown);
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
        return Mono
            .zip(
                stateChecker
                    .checkState(this)
                    .switchIfEmpty(Mono.defer(() -> DEFAULT_STATE_CHECKER.checkState(this)))
                    .defaultIfEmpty(DeviceState.online),
                this.getState()
            )
            .flatMap(tp2 -> {
                byte newer = tp2.getT1();
                byte old = tp2.getT2();
                //最新的状态与缓存中的状态不一致.
                if (newer != old) {
                    log.info("device[{}] state changed from {} to {}", this.getDeviceId(), old, newer);
                    Map<String, Object> configs = new HashMap<>();
                    configs.put("state", newer);
                    if (newer == DeviceState.online) {
                        configs.put("onlineTime", System.currentTimeMillis());
                    } else if (newer == DeviceState.offline) {
                        configs.put("offlineTime", System.currentTimeMillis());
                    }
                    return this
                        .setConfigs(configs)
                        .thenReturn(newer);
                }
                return Mono.just(newer);
            })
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
        return this
            .setConfigs(
                //selfManageState.value(true),
                connectionServerId.value(""),
                sessionId.value(""),
                ConfigKey.of("offlineTime").value(System.currentTimeMillis()),
                stateKey.value(DeviceState.offline)
            )
            .doOnError(err -> log.error("offline device error", err));
    }

    @Override
    public Mono<Boolean> online(String serverId, String sessionId, String address) {
        return this
            .setConfigs(
                //  selfManageState.value(true),
                connectionServerId.value(serverId),
                DeviceConfigKey.sessionId.value(sessionId),
                ConfigKey.of("address").value(address),
                ConfigKey.of("onlineTime").value(System.currentTimeMillis()),
                stateKey.value(DeviceState.online)
            )
            .doOnError(err -> log.error("online device error", err));
    }

    @Override
    public Mono<Boolean> online(String serverId, String address, long onlineTime) {

        Map<String, Object> configs = new HashMap<>(4);
        configs.put(connectionServerId.getKey(), serverId);
        configs.put(stateKey.getKey(), DeviceState.online);

        if (null != address) {
            configs.put("address", address);
        }
        if (onlineTime > 0) {
            configs.put("onlineTime", onlineTime);
        }

        return storageMono.flatMap(storage -> storage.supportsAtomicUpdates()
            ? writeState(storage, configs, null, null, onlineTime > 0 ? onlineTime : null).hasElement()
            : storage.setConfigs(configs))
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
        return storageMono.flatMap(storage -> configs.containsKey("state") && storage.supportsAtomicUpdates()
            ? writeState(storage, configs, null, null, null).hasElement() : storage.setConfigs(configs));
    }

    @Override
    public Mono<Boolean> setConfig(String key, Object value) {
        if (!"state".equals(key)) return StorageConfigurable.super.setConfig(key, value);
        return storageMono.flatMap(storage -> storage.supportsAtomicUpdates()
            ? writeState(storage, Collections.singletonMap(key, value), null, null, null).hasElement()
            : storage.setConfig(key, value));
    }

    @Override
    public Mono<Boolean> removeConfig(String key) {
        return removeConfigs(Collections.singleton(key));
    }

    @Override
    public Mono<Boolean> removeConfigs(Collection<String> keys) {
        if (!keys.contains("state")) return StorageConfigurable.super.removeConfigs(keys);
        return storageMono.flatMap(storage -> {
            if (!storage.supportsAtomicUpdates()) return storage.remove(keys);
            Map<String, Object> changes = new HashMap<>();
            keys.forEach(key -> changes.put(key, null));
            return writeState(storage, changes, null, null, null).hasElement();
        });
    }

    @Override
    public Mono<Value> getAndRemoveConfig(String key) {
        if (!"state".equals(key)) return StorageConfigurable.super.getAndRemoveConfig(key);
        return storageMono.flatMap(storage -> {
            if (!storage.supportsAtomicUpdates()) return storage.getAndRemove(key);
            return removeState(storage);
        });
    }

    private Mono<Value> removeState(ConfigStorage storage) {
        return Mono.defer(() -> storage.getConfig(STATE_SNAPSHOT).map(Value::asString).defaultIfEmpty("")
            .flatMap(raw -> storage.getConfig("state").map(java.util.Optional::of)
                .defaultIfEmpty(java.util.Optional.empty()).flatMap(old -> {
                    DeviceStateSnapshot previous = raw.isEmpty()
                        ? new DeviceStateSnapshot(old.map(value -> value.as(Byte.class)).orElse(DeviceState.unknown), null, 0, 0)
                        : ObjectMappers.parseJson(raw, DeviceStateSnapshot.class);
                    Map<String, Object> changes = new HashMap<>();
                    changes.put("state", null);
                    changes.put(STATE_SNAPSHOT, ObjectMappers.toJsonString(new DeviceStateSnapshot(DeviceState.unknown,
                        null, System.currentTimeMillis(), Math.addExact(previous.getRevision(), 1))));
                    return storage.compareAndSet(STATE_SNAPSHOT, raw.isEmpty() ? null : raw, changes)
                        .flatMap(ok -> ok ? Mono.justOrEmpty(old) : removeState(storage));
                })));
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
