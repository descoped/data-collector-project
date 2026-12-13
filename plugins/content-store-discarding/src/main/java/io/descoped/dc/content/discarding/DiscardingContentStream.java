package io.descoped.dc.content.discarding;

import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.ContentTopics;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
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
    // the consumers open, each its caller's own, as the rawdata store gives them
    private final Set<DiscardingContentStreamConsumer> consumers = ConcurrentHashMap.newKeySet();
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
    public ContentStreamConsumer consumer(String topic) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        ContentTopics.requireValid(topic);
        DiscardingContentStreamConsumer consumer = new DiscardingContentStreamConsumer(topic, consumers::remove);
        consumers.add(consumer);
        if (isClosed()) {
            // the stream closed meanwhile, after it closed the consumers it had
            consumer.close();
            throw new ClosedContentStreamException();
        }
        return consumer;
    }

    @Override
    public void closeAndRemoveProducer(String topic) {
        DiscardingContentStreamProducer producer = producerMap.remove(topic);
        if (producer != null) {
            producer.close();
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
            for (DiscardingContentStreamConsumer consumer : List.copyOf(consumers)) {
                consumer.close();
            }
            producerMap.clear();
            consumers.clear();
        }
    }
}
