package org.jetlinks.core.server.session;

import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Objects;

/**
 * 显式保留同一设备的条件发布能力；普通 KeepOnlineSession 不启用此能力。
 */
public final class ConditionalKeepOnlineSession extends KeepOnlineSession implements ConditionalDeviceSession {

    public ConditionalKeepOnlineSession(ConditionalDeviceSession parent, Duration keepAliveTimeOut) {
        super(Objects.requireNonNull(parent, "parent"), keepAliveTimeOut);
    }

    @Override
    public Mono<Boolean> publishConnection(String serverId, long onlineTime) {
        return Mono.defer(() -> ((ConditionalDeviceSession) getParent()).publishConnection(serverId, onlineTime));
    }

    @Override
    public Mono<Boolean> unpublishConnection(String serverId, long offlineTime) {
        return Mono.defer(() -> ((ConditionalDeviceSession) getParent()).unpublishConnection(serverId, offlineTime));
    }

    @Override
    public void replaceWith(DeviceSession session) {
        if (!(session instanceof ConditionalDeviceSession)
            || !Objects.equals(getDeviceId(), session.getDeviceId())) {
            throw new IllegalArgumentException("replacement must be a conditional session for the same device");
        }
        super.replaceWith(session);
    }
}
