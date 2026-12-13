package io.descoped.dc.content.rawdata;

import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.ContentTopics;
import io.descoped.rawdata.api.RawdataClient;
import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.rawdata.api.spi.RawdataLimits;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A content stream on a rawdata-client topic: producers publish content as rawdata messages, optionally encrypted.
 */
public class RawdataClientContentStream implements ContentStream {

    private final RawdataClient client;
    // null when the stream does not encrypt
    private final ContentKeys keys;
    private final RawdataLimits limits;
    // the last position this stream has written to each topic: known when the write returns, and kept when the
    // topic's producer closes, so the answer never goes back to what the client could see before an upload
    private final Map<String, String> lastPositions = new ConcurrentHashMap<>();
    private final Map<String, RawdataClientContentStreamProducer> producerMap = new ConcurrentHashMap<>();
    // the consumers open, each its caller's own: two readers of a topic never share one
    private final Set<RawdataClientContentStreamConsumer> consumers = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /**
     * Creates a stream that writes content as given, for a client with the default limits
     * ({@link RawdataLimits#DEFAULT}).
     *
     * @param client the rawdata client
     */
    public RawdataClientContentStream(RawdataClient client) {
        this(client, null);
    }

    /**
     * Creates a stream whose producers encrypt manifests and copies with {@code keys}, for a client with the default
     * limits ({@link RawdataLimits#DEFAULT}).
     *
     * @param client            the rawdata client
     * @param keys              the keys of the store; {@code null} when it does not encrypt
     */
    public RawdataClientContentStream(RawdataClient client, ContentKeys keys) {
        this(client, keys, RawdataLimits.DEFAULT);
    }

    /**
     * Creates a stream for a client with the given limits, whose producers encrypt manifests and copies with
     * {@code keys}.
     *
     * @param client            the rawdata client
     * @param keys              the keys of the store; {@code null} when it does not encrypt
     * @param limits            the client's limits, as its provider is configured ({@link RawdataLimits#of})
     */
    public RawdataClientContentStream(RawdataClient client, ContentKeys keys, RawdataLimits limits) {
        this.client = client;
        this.keys = keys;
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    @Override
    public String lastPosition(String topic) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        // what this store has published to the topic is its last position at once, in every provider; the client
        // shows it only once it is visible, which on disk or in a bucket is after an upload
        String published = lastPositions.get(ContentTopics.requireValid(topic));
        if (published != null) {
            return published;
        }
        RawdataMessage message = client.lastMessage(topic);
        return message != null ? message.position() : null;
    }

    @Override
    public ContentStreamBuffer lastMessage(String topic) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        RawdataMessage message = client.lastMessage(topic);
        return message != null ? RawdataClientContentStreamBuffer.of(message) : null;
    }

    @Override
    public ContentStreamProducer producer(String topic) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        // a producer whose write the client failed has left, so the topic gets a new one here, and the client a new
        // writer when its writer failed; while the cause lasts, client.producer throws and nothing is kept
        return producerMap.computeIfAbsent(topic, p -> new RawdataClientContentStreamProducer(client.producer(topic), this::left, keys, limits,
                lastPositions::put));
    }

    // a producer that ended leaves the map, and a newer producer of its topic stays. After a failed write the topic's
    // last position is the client's again: a call that failed may have left complete blocks on disk, which the next
    // writer uploads before its producer is given, and the client's last message after that is exact
    private void left(RawdataClientContentStreamProducer producer, boolean failed) {
        if (failed) {
            lastPositions.remove(producer.topic());
        }
        producerMap.remove(producer.topic(), producer);
    }

    @Override
    public ContentStreamConsumer consumer(String topic) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        RawdataClientContentStreamConsumer consumer = new RawdataClientContentStreamConsumer(client.consumer(topic),
                consumers::remove);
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
        RawdataClientContentStreamProducer producer = producerMap.remove(topic);
        if (producer != null) {
            producer.close();
        }
    }

    /**
     * Whether the stream is closed.
     *
     * @return true after {@link #close()}
     */
    public boolean isClosed() {
        return closed.get();
    }

    // each producer and consumer is closed, and the client last, whatever failed before: the first failure is thrown,
    // the others suppressed in it, so a producer whose writer failed never keeps the client, and its folder lock, open
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            RuntimeException failure = null;
            for (RawdataClientContentStreamProducer producer : List.copyOf(producerMap.values())) {
                failure = closed(producer::close, failure);
            }
            for (RawdataClientContentStreamConsumer consumer : List.copyOf(consumers)) {
                failure = closed(consumer::close, failure);
            }
            producerMap.clear();
            consumers.clear();
            failure = closed(client::close, failure);
            if (failure != null) {
                throw failure;
            }
        }
    }

    private static RuntimeException closed(Runnable close, RuntimeException failure) {
        try {
            close.run();
            return failure;
        } catch (RuntimeException e) {
            if (failure == null) {
                return e;
            }
            failure.addSuppressed(e);
            return failure;
        }
    }
}
