package io.descoped.dc.content.provider.discarding;

import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * A consumer of a topic of the {@code discarding} store. The content is dropped, so there is never a message to
 * receive.
 */
public class DiscardingContentStreamConsumer implements ContentStreamConsumer {

    private final String topic;
    private final Consumer<String> closeAndRemoveConsumer;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /**
     * Creates the consumer of a topic.
     *
     * @param topic                  the topic
     * @param closeAndRemoveConsumer called with the topic when the consumer closes
     */
    public DiscardingContentStreamConsumer(String topic, Consumer<String> closeAndRemoveConsumer) {
        this.topic = topic;
        this.closeAndRemoveConsumer = closeAndRemoveConsumer;
    }

    @Override
    public String topic() {
        return topic;
    }

    /**
     * {@inheritDoc}
     *
     * @return {@code null}, at once: the content is dropped
     */
    @Override
    public ContentStreamBuffer receive(int timeout, TimeUnit unit) throws InterruptedException, ClosedContentStreamException {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        return null;
    }

    @Override
    public void seek(long timestamp) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
    }

    @Override
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            closeAndRemoveConsumer.accept(topic);
        }
    }
}
