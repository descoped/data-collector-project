package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.MetadataContent;
import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.rawdata.api.RawdataProducer;
import io.descoped.rawdata.api.spi.RawdataLimits;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * A producer to a rawdata-client topic: it buffers messages by position and publishes them when their position is
 * published, with a manifest of the documents in each message. What one publish holds goes to rawdata-client in as many
 * calls as its publish limit needs, in order, so many large messages are never refused together.
 */
public class RawdataClientContentStreamProducer implements ContentStreamProducer {

    private final RawdataProducer producer;
    private final Consumer<String> closeAndRemoveProducer;
    // null when the stream does not encrypt
    private final ContentKeys keys;
    private final AtomicBoolean closed = new AtomicBoolean(false);
    // in the order produced, so what is left when the producer closes is written in that order; guarded by itself
    private final Map<String, List<RawdataMessage>> bufferMap = new LinkedHashMap<>();
    private final ContentStoreLimits contentStoreLimits;
    private final BiConsumer<String, String> lastPosition;

    /**
     * Creates the producer for a client with the default limits ({@link RawdataLimits#DEFAULT}). For a client
     * configured with a lower {@code rawdata.limits.max-publish-bytes}, use the constructor that takes the limits:
     * with this one, a publish over the client's limit is refused.
     *
     * @param producer               the rawdata producer
     * @param closeAndRemoveProducer called with the topic when the producer is closed
     * @param keys                   the keys that encrypt the manifest, and a copy; {@code null} for none
     */
    public RawdataClientContentStreamProducer(RawdataProducer producer, Consumer<String> closeAndRemoveProducer, ContentKeys keys) {
        this(producer, closeAndRemoveProducer, keys, RawdataLimits.DEFAULT);
    }

    /**
     * Creates the producer for a client with the given limits.
     *
     * @param producer               the rawdata producer
     * @param closeAndRemoveProducer called with the topic when the producer is closed
     * @param keys                   the keys that encrypt the manifest, and a copy; {@code null} for none
     * @param limits                 the limits of the producer's client, as its provider is configured
     */
    public RawdataClientContentStreamProducer(RawdataProducer producer, Consumer<String> closeAndRemoveProducer, ContentKeys keys,
                                              RawdataLimits limits) {
        this(producer, closeAndRemoveProducer, keys, limits, (topic, position) -> {
        });
    }

    /**
     * Creates the producer for a client with the given limits, of a stream that keeps the last position written.
     *
     * @param producer               the rawdata producer
     * @param closeAndRemoveProducer called with the topic when the producer is closed
     * @param keys                   the keys that encrypt the manifest, and a copy; {@code null} for none
     * @param limits                 the limits of the producer's client, as its provider is configured
     * @param lastPosition           called with the topic and the last position of each write, when the write returns
     */
    public RawdataClientContentStreamProducer(RawdataProducer producer, Consumer<String> closeAndRemoveProducer, ContentKeys keys,
                                              RawdataLimits limits, BiConsumer<String, String> lastPosition) {
        Objects.requireNonNull(limits, "limits");
        this.contentStoreLimits = new ContentStoreLimits(limits.maxPositionBytes(), limits.maxPublishBytes());
        this.producer = producer;
        this.closeAndRemoveProducer = closeAndRemoveProducer;
        this.keys = keys;
        this.lastPosition = Objects.requireNonNull(lastPosition, "lastPosition");
    }

    @Override
    public ContentStreamBuffer.Builder builder() {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        return new RawdataClientContentStreamBuffer.Builder();
    }

    @Override
    public ContentStreamProducer copy(String fromTopic, ContentStreamBuffer buffer) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        Objects.requireNonNull(fromTopic, "fromTopic");

        RawdataMessage message = createRawdataMessage(buffer, keys == null ? null
                : (contentKey, stored) -> keys.reencrypt(fromTopic, producer.topic(), buffer.position(), contentKey, stored));
        bufferMessage(message);

        return this;
    }

    @Override
    public ContentStreamProducer produce(ContentStreamBuffer.Builder bufferBuilder) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }

        ContentStreamBuffer contentBuffer = prepareContentBuffer(bufferBuilder);
        RawdataMessage message = createRawdataMessage(contentBuffer, null);
        bufferMessage(message);

        return this;
    }

    @Override
    public void publish(String... positions) throws ClosedContentStreamException {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }

        List<RawdataMessage> messages = new ArrayList<>();
        synchronized (bufferMap) {
            for (String position : positions) {
                List<RawdataMessage> bufferedMessages = bufferMap.remove(position);
                if (bufferedMessages != null) {
                    messages.addAll(bufferedMessages);
                }
            }
        }

        publishInCalls(messages);
    }

    // in order, in as many calls as the publish limit needs; a message the limit cannot hold is refused alone. The
    // store checks each call itself, as every content store does, before the client is given it
    private void publishInCalls(List<RawdataMessage> messages) {
        for (List<RawdataMessage> call : contentStoreLimits.calls(messages, RawdataClientContentStreamProducer::size)) {
            for (RawdataMessage message : call) {
                contentStoreLimits.requirePublishable(message.position(), size(message));
            }
            producer.publish(call.toArray(new RawdataMessage[0]));
            lastPosition.accept(producer.topic(), call.getLast().position());
        }
    }

    // what a message counts toward the publish limit, as every content store counts it; the same number as
    // RawdataLimits.size for a message without an ordering group, and the store sets none
    static long size(RawdataMessage message) {
        Map<String, Integer> storedLengths = new LinkedHashMap<>();
        for (String key : message.keys()) {
            storedLengths.put(key, message.length(key));
        }
        return ContentStoreLimits.size(message.position(), storedLengths);
    }

    private ContentStreamBuffer prepareContentBuffer(ContentStreamBuffer.Builder bufferBuilder) {
        byte[] manifestJson = MetadataContent.manifest(bufferBuilder.manifest());

        if (keys != null) {
            manifestJson = keys.encrypt(producer.topic(), bufferBuilder.position(), MetadataContent.CONTENT_KEY, manifestJson);
        }

        bufferBuilder.buffer(MetadataContent.CONTENT_KEY, manifestJson, null);

        return bufferBuilder.build();
    }

    // each content as it is, or as copy gives it for this topic
    private RawdataMessage createRawdataMessage(ContentStreamBuffer buffer, BiFunction<String, byte[], byte[]> copied) {
        RawdataMessage.Builder messageBuilder = RawdataMessage.builder();

        if (buffer.id() != null) {
            messageBuilder.id(buffer.id());
        }
        messageBuilder.position(buffer.position());

        for (Map.Entry<String, byte[]> entry : Objects.requireNonNull(buffer.data(), "A buffer without data").entrySet()) {
            messageBuilder.put(entry.getKey(), copied == null ? entry.getValue() : copied.apply(entry.getKey(), entry.getValue()));
        }

        return messageBuilder.build();
    }

    private void bufferMessage(RawdataMessage message) {
        synchronized (bufferMap) {
            bufferMap.computeIfAbsent(message.position(), k -> new ArrayList<>()).add(message);
        }
    }

    /**
     * Whether the producer is closed.
     *
     * @return true after {@link #close()}
     */
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                // Publish all remaining buffered messages
                publishAllBufferedMessages();
            } finally {
                closeAndRemoveProducer.accept(producer.topic());
                producer.close();
            }
        }
    }

    private void publishAllBufferedMessages() {
        List<RawdataMessage> allMessages = new ArrayList<>();
        synchronized (bufferMap) {
            for (List<RawdataMessage> messages : bufferMap.values()) {
                allMessages.addAll(messages);
            }
            bufferMap.clear();
        }
        publishInCalls(allMessages);
    }
}