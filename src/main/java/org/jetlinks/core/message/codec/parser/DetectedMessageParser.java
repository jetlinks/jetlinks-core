package org.jetlinks.core.message.codec.parser;

import org.jetlinks.core.message.codec.EncodedMessage;
import org.jetlinks.core.message.codec.MessageParser;
import org.jetlinks.core.monitor.metrics.ObjectMetrics;
import org.jetlinks.core.monitor.metrics.MetricRegistration;
import reactor.core.Disposable;
import reactor.core.Disposables;

import java.util.List;

public class DetectedMessageParser implements MessageParser {

    final Disposable.Swap delegate = Disposables.swap();
    private volatile ObjectMetrics<MessageParser> observation;
    private MetricRegistration selectedObservation;

    public DetectedMessageParser(MessageParser parser) {
        update(parser);
    }

    @Override
    public List<? extends EncodedMessage> handle(EncodedMessage message) {
        if (delegate.get() instanceof MessageParser parser) {
            return parser.handle(message);
        }
        return List.of();
    }


    public void update(MessageParser parser) {
        delegate.update(parser);
        refreshObservation();
    }

    /** Wrapper identity is stable; the selected child's identity changes with its actual parser instance. */
    @Override
    public ObjectMetrics<?> observation() {
        if (observation == null && !delegate.isDisposed()) {
            synchronized (this) {
                if (observation == null && !delegate.isDisposed())
                    observation = new ObjectMetrics<>(MessageParser.class, this);
            }
            refreshObservation();
        }
        return observation;
    }

    private void refreshObservation() {
        ObjectMetrics<MessageParser> view = observation;
        if (view == null) return;
        Disposable current = delegate.get();
        ObjectMetrics<?> selected = null;
        try {
            if (current instanceof MessageParser parser) selected = parser.observation();
        } catch (Throwable error) {
            reactor.core.Exceptions.throwIfFatal(error);
        }
        synchronized (this) {
            if (view != observation || view.isDisposed() || current != delegate.get()) return;
            if (selectedObservation != null) selectedObservation.dispose();
            selectedObservation = null;
            try {
                if (selected != null) selectedObservation = view.observe("selected", selected);
            } catch (Throwable error) {
                reactor.core.Exceptions.throwIfFatal(error);
                // Optional observer failures leave unknown values without changing the business parser.
            }
        }
    }

    @Override
    public void dispose() {
        // Delegate lifecycle callbacks may re-enter the wrapper; never hold its observer lock while invoking them.
        try {
            delegate.dispose();
        } finally {
            synchronized (this) {
                if (selectedObservation != null) selectedObservation.dispose();
                selectedObservation = null;
                if (observation != null) observation.dispose();
            }
        }
    }
}
