package io.descoped.dc.content.discarding;

import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.MetadataContent;

import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.rawdata.api.spi.RawdataLimits;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The producer of a topic of the {@code discarding} store. It takes what a producer of a real store takes, checks a
 * publish against the same limits in the same order, and keeps only the last position of each write.
 */
public class DiscardingContentStreamProducer implements ContentStreamProducer {

    // what is kept of a produced position: enough to check it against the limits
    private record Produced(String position, long size) {
    }

    private final String topic;
    private final BiConsumer<String, String> lastPosition;
    private final Consumer<String> closeAndRemoveProducer;
    // the client's limits, which a publish is refused by, and the same numbers as the store reports them
    private final RawdataLimits limits;
    private final ContentStoreLimits writes;
    // in the order produced, so what is left when the producer closes is written in that order; guarded by itself
    private final Map<String, List<Produced>> bufferMap = new LinkedHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /**
     * Creates the producer of a topic.
     *
     * @param topic                  the topic
     * @param lastPosition           called with the topic and the last position of each write
     * @param closeAndRemoveProducer called with the topic when the producer closes
     * @param limits                 the limits a publish is checked against
     */
    public DiscardingContentStreamProducer(String topic, BiConsumer<String, String> lastPosition, Consumer<String> closeAndRemoveProducer,
                                           RawdataLimits limits) {
        this.topic = topic;
        this.lastPosition = lastPosition;
        this.closeAndRemoveProducer = closeAndRemoveProducer;
        this.limits = Objects.requireNonNull(limits, "limits");
        this.writes = new ContentStoreLimits(limits.maxPositionBytes(), limits.maxPublishBytes());
    }

    @Override
    public ContentStreamBuffer.Builder builder() {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        return new DiscardingContentStreamBuffer.Builder();
    }

    @Override
    public ContentStreamProducer copy(String fromTopic, ContentStreamBuffer buffer) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        bufferProduced(buffer);
        return this;
    }

    @Override
    public ContentStreamProducer produce(ContentStreamBuffer.Builder bufferBuilder) {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        // the manifest is a content of the position, as in a store that keeps it, so the sizes are the same
        bufferBuilder.buffer(MetadataContent.CONTENT_KEY, MetadataContent.manifest(bufferBuilder.manifest()), null);
        bufferProduced(bufferBuilder.build());
        return this;
    }

    private void bufferProduced(ContentStreamBuffer buffer) {
        if (buffer.position() == null) {
            throw new IllegalArgumentException("position cannot be null");
        }
        Produced produced = new Produced(buffer.position(), size(buffer.position(), lengths(buffer)));
        synchronized (bufferMap) {
            bufferMap.computeIfAbsent(buffer.position(), k -> new ArrayList<>()).add(produced);
        }
    }

    // what a position counts toward a write, as the rawdata client counts a message (RawdataLimits.size, from the
    // client's own overheads): this store has no message, only the lengths of what it was given
    private static long size(String position, Map<String, Integer> lengths) {
        long size = RawdataLimits.MESSAGE_OVERHEAD_BYTES + utf8Length(position);
        for (Map.Entry<String, Integer> content : lengths.entrySet()) {
            size += RawdataLimits.CONTENT_OVERHEAD_BYTES + utf8Length(content.getKey()) + content.getValue();
        }
        return size;
    }

    private static long utf8Length(String value) {
        return value.getBytes(StandardCharsets.UTF_8).length;
    }

    // a buffer of this store knows its lengths; a buffer copied from another store has its content
    private static Map<String, Integer> lengths(ContentStreamBuffer buffer) {
        if (buffer instanceof DiscardingContentStreamBuffer discarding) {
            return discarding.lengths();
        }
        Map<String, Integer> lengths = new LinkedHashMap<>();
        Objects.requireNonNull(buffer.data(), "A buffer without data").forEach((key, content) -> lengths.put(key, content.length));
        return lengths;
    }

    @Override
    public void publish(String... positions) throws ClosedContentStreamException {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        List<Produced> produced = new ArrayList<>();
        synchronized (bufferMap) {
            for (String position : positions) {
                List<Produced> buffered = bufferMap.remove(position);
                if (buffered != null) {
                    produced.addAll(buffered);
                }
            }
        }
        publishInCalls(produced);
    }

    // in order, in as many writes as the publish limit needs; a write is checked before its last position is kept
    private void publishInCalls(List<Produced> produced) {
        for (List<Produced> call : writes.calls(produced, Produced::size)) {
            for (Produced one : call) {
                requirePublishable(one);
            }
            lastPosition.accept(topic, call.getLast().position());
        }
    }

    // refuses as the rawdata store does, in the client's words, which name the keys that set the limits. A position
    // too long is the client's own refusal, of a message that has the position and nothing else; a write too large is
    // worded as the client words it, which LimitsAgreeWithRawdataClientTest holds to the client's
    private void requirePublishable(Produced one) {
        limits.requirePublishable(RawdataMessage.builder().position(one.position()).build());
        if (one.size() > limits.maxPublishBytes()) {
            throw new IllegalArgumentException("A publish call carries at most " + limits.maxPublishBytes() + " bytes ('"
                    + RawdataLimits.MAX_PUBLISH_BYTES + "'): more in 1 message(s)");
        }
    }

    /**
     * Whether the producer is closed.
     *
     * @return {@code true} once closed
     */
    public boolean isClosed() {
        return closed.get();
    }

    /**
     * Publishes what is produced and not published, as a producer of a real store does, and closes.
     */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            try {
                List<Produced> remaining = new ArrayList<>();
                synchronized (bufferMap) {
                    bufferMap.values().forEach(remaining::addAll);
                    bufferMap.clear();
                }
                publishInCalls(remaining);
            } finally {
                closeAndRemoveProducer.accept(topic);
            }
        }
    }
}
