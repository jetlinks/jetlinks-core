package org.jetlinks.core.cache;

import lombok.extern.slf4j.Slf4j;
import reactor.core.Exceptions;
import reactor.core.Scannable;
import reactor.core.publisher.Sinks;

/**
 * The unicast sink signals termination before draining its buffer. Serialize termination
 * with queue access so even a queue that rejects reads after close can finish draining.
 */
@Slf4j
final class UnicastFileQueue<T> extends FileQueueProxy<T> {

    final Sinks.Many<T> sink;
    private final boolean clearWhenDispose;
    private boolean terminating;
    private boolean closed;

    UnicastFileQueue(FileQueue<T> queue, boolean clearWhenDispose) {
        super(queue);
        this.clearWhenDispose = clearWhenDispose;
        sink = Sinks.unsafe().many().unicast().onBackpressureBuffer(this, this::onTerminate);
    }

    private synchronized void onTerminate() {
        terminating = true;
        if (isEmpty() || retainOnCancel()) {
            close();
        }
    }

    private boolean retainOnCancel() {
        return !clearWhenDispose && sink.scan(Scannable.Attr.CANCELLED);
    }

    @Override
    public synchronized T poll() {
        if (closed) {
            return null;
        }
        // With a discard hook Reactor polls instead of clearing, even on cancellation after completion.
        if (retainOnCancel()) {
            close();
            return null;
        }
        T value = super.poll();
        if (terminating && super.isEmpty()) {
            close();
        }
        return value;
    }

    @Override
    public synchronized void clear() {
        try {
            if (!closed && clearWhenDispose) {
                super.clear();
            }
        } finally {
            close();
        }
    }

    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            try {
                super.close();
            } catch (Throwable error) {
                // poll may already have removed the final item. Let Reactor deliver it and the original signal.
                Exceptions.throwIfFatal(error);
                log.warn("Failed to close the unicast file queue", error);
            }
        }
    }

    @Override
    public synchronized boolean offer(T value) {
        return !closed && super.offer(value);
    }

    @Override
    public synchronized boolean isEmpty() {
        return closed || super.isEmpty();
    }

    @Override
    public synchronized int size() {
        return closed ? 0 : super.size();
    }
}
