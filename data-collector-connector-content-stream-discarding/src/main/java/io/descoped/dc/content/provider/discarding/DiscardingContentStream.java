package io.descoped.dc.content.provider.discarding;

import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.content.ContentStreamCursor;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.ContentTopics;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The content stream of the {@code discarding} store: it keeps the last position written to each topic, in memory,
 * and nothing else. It has no last message and its consumers receive nothing.
 */
public class DiscardingContentStream implements ContentStream {

    private final ContentStoreLimits limits;
    private final Map<String, String> lastPositions = new ConcurrentHashMap<>();
    private final Map<String, DiscardingContentStreamProducer> producerMap = new ConcurrentHashMap<>();
    private final Map<String, DiscardingContentStreamConsumer> consumerMap = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /**
     * Creates a stream with the default limits.
     */
    public DiscardingContentStream() {
        this(ContentStoreLimits.DEFAULT);
    }

    /**
     * Creates a stream whose producers check a publish against the given limits.
     *
     * @param limits the limits
     */
    public DiscardingContentStream(ContentStoreLimits limits) {
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    @Override
    public String lastPosition(String topic) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        return lastPositions.get(ContentTopics.requireValid(topic));
    }

    /**
     * {@inheritDoc}
     *
     * @return {@code null}: the content is dropped
     */
    @Override
    public ContentStreamBuffer lastMessage(String topic) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        ContentTopics.requireValid(topic);
        return null;
    }

    @Override
    public ContentStreamProducer producer(String topic) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        ContentTopics.requireValid(topic);
        return producerMap.computeIfAbsent(topic, t -> new DiscardingContentStreamProducer(t, lastPositions::put, this::closeAndRemoveProducer, limits));
    }

    @Override
    public ContentStreamConsumer consumer(String topic, ContentStreamCursor cursor) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        ContentTopics.requireValid(topic);
        return consumerMap.computeIfAbsent(topic, t -> new DiscardingContentStreamConsumer(t, this::closeAndRemoveConsumer));
    }

    @Override
    public void closeAndRemoveProducer(String topic) {
        DiscardingContentStreamProducer producer = producerMap.remove(topic);
        if (producer != null) {
            producer.close();
        }
    }

    @Override
    public void closeAndRemoveConsumer(String topic) {
        DiscardingContentStreamConsumer consumer = consumerMap.remove(topic);
        if (consumer != null) {
            consumer.close();
        }
    }

    /**
     * Whether the stream is closed.
     *
     * @return {@code true} once closed
     */
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            for (DiscardingContentStreamProducer producer : producerMap.values()) {
                producer.close();
            }
            for (DiscardingContentStreamConsumer consumer : consumerMap.values()) {
                consumer.close();
            }
            producerMap.clear();
            consumerMap.clear();
        }
    }
}
