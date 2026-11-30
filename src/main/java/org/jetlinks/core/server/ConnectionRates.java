package org.jetlinks.core.server;

import org.jetlinks.core.monitor.metrics.RecentRateMeter;
import java.io.Serializable;
import java.util.List;

/**
 * Same-window received bytes/s, sent bytes/s and protocol messages/s, with an epoch-millisecond cutoff.
 * @since 1.3.3
 */
public record ConnectionRates(double receive, double send, double messages, long sampledAt, long windowMillis) implements Serializable {
    /** A window spanning the latest physical connection cannot describe the new connection's rate. */
    public static ConnectionRates from(RecentRateMeter.Snapshot snapshot, long connectedAt) {
        return snapshot.ready() && snapshot.sampleTime() - snapshot.windowMillis() >= connectedAt
            ? new ConnectionRates(snapshot.rates().get(0), snapshot.rates().get(1),
            snapshot.rates().get(2), snapshot.sampleTime(), snapshot.windowMillis()) : null;
    }

    /** Missing source coverage is unknown, rather than a partially summed device rate. */
    public static ConnectionRates aggregate(List<ConnectionRates> rates) {
        if (rates.isEmpty()) return null;
        double receive = 0, send = 0, messages = 0;
        long at = Long.MAX_VALUE, latest = 0, window = -1;
        for (ConnectionRates rate : rates) {
            if (rate == null || rate.sampledAt <= 0 || rate.windowMillis <= 0
                || !Double.isFinite(rate.receive) || !Double.isFinite(rate.send) || !Double.isFinite(rate.messages)
                || rate.receive < 0 || rate.send < 0 || rate.messages < 0
                || window != -1 && window != rate.windowMillis) return null;
            receive += rate.receive; send += rate.send; messages += rate.messages;
            at = Math.min(at, rate.sampledAt); latest = Math.max(latest, rate.sampledAt); window = rate.windowMillis;
        }
        return Double.isFinite(receive) && Double.isFinite(send) && Double.isFinite(messages) && latest - at < window
            ? new ConnectionRates(receive, send, messages, at, window) : null;
    }
}
