package org.jetlinks.core.message.codec.parser;

import org.jetlinks.core.message.codec.EncodedMessage;
import org.jetlinks.core.message.codec.MessageParser;
import org.jetlinks.core.monitor.metrics.ObjectMetrics;
import reactor.core.Disposable;
import reactor.core.Disposables;

import java.util.List;

public class DetectedMessageParser implements MessageParser {

    final Disposable.Swap delegate = Disposables.swap();
    private final long observationId = ObjectMetrics.newInstanceId();

    public DetectedMessageParser(MessageParser parser) {
        update(parser);
    }

    @Override
    public List<? extends EncodedMessage> handle(EncodedMessage message) {
        if (delegate.get() instanceof MessageParser parser) return parser.handle(message);
        return List.of();
    }

    public void update(MessageParser parser) {
        delegate.update(parser);
    }

    /** 每次读取创建临时引用；包装器编号稳定，selected按采样时的实际parser获取。 */
    @Override
    public ObjectMetrics<?> observation() {
        if (delegate.isDisposed()) return null;
        var view = new ObjectMetrics<>(MessageParser.class, this, observationId);
        view.observeSource("selected", () -> {
            var current = delegate.get();
            return current instanceof MessageParser parser ? parser.observation() : null;
        });
        return view;
    }

    @Override
    public void dispose() {
        delegate.dispose();
    }
}
