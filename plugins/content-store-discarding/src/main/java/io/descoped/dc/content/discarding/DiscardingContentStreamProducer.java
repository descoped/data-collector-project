package io.descoped.dc.content.discarding;

import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.MetadataContent;

import io.descoped.rawdata.api.RawdataMessage;
import io.descoped.rawdata.api.spi.RawdataLimits;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * The producer of a topic of the {@code discarding} store. It buffers the messages a producer of the {@code rawdata}
 * store would write, has the rawdata client check them at the publish, and drops them: only the last position of each
 * write is kept.
 */
public class DiscardingContentStreamProducer implements ContentStreamProducer {

    private final String topic;
    private final BiConsumer<String, String> lastPosition;
    private final Consumer<String> closeAndRemoveProducer;
    // the client's limits, which a publish is refused by, and the same numbers as the store reports them
    private final RawdataLimits limits;
    private final ContentStoreLimits writes;
    // in the order produced, so what is left when the producer closes is written in that order; guarded by itself
    private final Map<String, List<RawdataMessage>> bufferMap = new LinkedHashMap<>();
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
        RawdataMessage.Builder message = RawdataMessage.builder().position(buffer.position());
        Objects.requireNonNull(buffer.data(), "A buffer without data").forEach(message::put);
        synchronized (bufferMap) {
            bufferMap.computeIfAbsent(buffer.position(), k -> new ArrayList<>()).add(message.build());
        }
    }

    @Override
    public void publish(String... positions) throws ClosedContentStreamException {
        if (isClosed()) {
            throw new ClosedContentStreamException();
        }
        List<RawdataMessage> produced = new ArrayList<>();
        synchronized (bufferMap) {
            for (String position : positions) {
                List<RawdataMessage> buffered = bufferMap.remove(position);
                if (buffered != null) {
                    produced.addAll(buffered);
                }
            }
        }
        publishInCalls(produced);
    }

    // in order, in as many writes as the publish limit needs; the client checks
    // each message, in its own words, before the last position of the write is kept
    private void publishInCalls(List<RawdataMessage> produced) {
        for (List<RawdataMessage> call : writes.calls(produced, RawdataLimits::size)) {
            for (RawdataMessage message : call) {
                limits.requirePublishable(message);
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
                List<RawdataMessage> remaining = new ArrayList<>();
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
