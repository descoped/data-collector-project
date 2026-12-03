package io.descoped.dc.content.provider.discarding;

import com.fasterxml.jackson.databind.node.ArrayNode;
import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.util.JsonParser;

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

    static final String MANIFEST_KEY = "manifest.json";

    // what is kept of a produced position: enough to check it against the limits
    private record Produced(String position, long size) {
    }

    private final String topic;
    private final BiConsumer<String, String> lastPosition;
    private final Consumer<String> closeAndRemoveProducer;
    private final ContentStoreLimits limits;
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
                                           ContentStoreLimits limits) {
        this.topic = topic;
        this.lastPosition = lastPosition;
        this.closeAndRemoveProducer = closeAndRemoveProducer;
        this.limits = Objects.requireNonNull(limits, "limits");
    }

    @Override
    public ContentStreamBuffer.Builder builder() {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        return new DiscardingContentStreamBuffer.Builder();
    }

    @Override
    public ContentStreamProducer copy(ContentStreamBuffer buffer) {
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
        JsonParser jsonParser = JsonParser.createJsonParser();
        ArrayNode arrayNode = jsonParser.createArrayNode();
        bufferBuilder.manifest().forEach(metadataContent -> arrayNode.add(metadataContent.getElementNode()));
        bufferBuilder.buffer(MANIFEST_KEY, jsonParser.toJSON(arrayNode).getBytes(), null);
        bufferProduced(bufferBuilder.build());
        return this;
    }

    private void bufferProduced(ContentStreamBuffer buffer) {
        if (buffer.position() == null) {
            throw new IllegalArgumentException("position cannot be null");
        }
        Produced produced = new Produced(buffer.position(), ContentStoreLimits.size(buffer.position(), lengths(buffer)));
        synchronized (bufferMap) {
            bufferMap.computeIfAbsent(buffer.position(), k -> new ArrayList<>()).add(produced);
        }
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
        for (List<Produced> call : limits.calls(produced, Produced::size)) {
            for (Produced one : call) {
                limits.requirePublishable(one.position(), one.size());
            }
            lastPosition.accept(topic, call.getLast().position());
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
