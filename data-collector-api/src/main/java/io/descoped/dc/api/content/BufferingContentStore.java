package io.descoped.dc.api.content;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * What every content store does the same way: it buffers the documents of a position until the position is
 * published, checks what it is given, counts it, and hands a published position to its content stream. A content
 * store provider extends it and says what its {@link #contentStream() stream} is and, if it changes the content on
 * the way to the stream, how ({@link #stored}). The rules it keeps are those of {@link ContentStore}.
 */
public abstract class BufferingContentStore implements ContentStore {

    private static final String PAGES_SUFFIX = "-pages";
    private static final String NOTHING_BUFFERED = "Nothing is buffered for a position of the publish, or it is named twice";

    private final ContentStoreLimits limits;
    private final HealthContentStreamMonitor monitor;
    private final Map<ContentStateKey, ContentStreamBuffer.Builder> contentBuffers = new ConcurrentHashMap<>();
    private final Map<String, Lock> lockByTopic = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /**
     * Creates a store with nothing buffered.
     *
     * @param limits the limits the store reports; its stream's producers check a publish against them
     */
    protected BufferingContentStore(ContentStoreLimits limits) {
        this.limits = Objects.requireNonNull(limits, "limits");
        this.monitor = new HealthContentStreamMonitor(this::isClosed, this::activePositionCount, this::activeBufferCount);
    }

    /**
     * What the store hands to its stream for a content. A store that encrypts overrides it.
     *
     * @param content the content as the store was given it
     * @return the content as it is stored: the same by default
     */
    protected byte[] stored(byte[] content) {
        return content;
    }

    @Override
    public void lock(String topic) {
        Lock lock = topicLock(topic);
        try {
            lock.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the lock of a topic", e);
        }
    }

    private Lock topicLock(String topic) {
        return lockByTopic.computeIfAbsent(topic, t -> new ReentrantLock());
    }

    @Override
    public void unlock(String topic) {
        Lock lock = lockByTopic.get(topic);
        lock.unlock();
    }

    @Override
    public String lastPosition(String topic) {
        return contentStream().lastPosition(topic);
    }

    @Override
    public Set<String> contentKeys(String topic, String position) {
        ContentStreamBuffer.Builder builder = contentBuffers.get(new ContentStateKey(topic, position));
        return (builder == null ? new HashSet<>() : builder.keys());
    }

    @Override
    public void addPaginationDocument(String topic, String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo) {
        long past = System.currentTimeMillis();
        String paginationDocumentTopic = topic + PAGES_SUFFIX;
        ContentStreamProducer producer = contentStream().producer(paginationDocumentTopic);
        requireDocument(position, contentKey, content, httpRequestInfo);
        MetadataContent manifest = metadata(paginationDocumentTopic, position, contentKey, content, MetadataContent.ResourceType.PAGE, httpRequestInfo, new LinkedHashMap<>());
        byte[] stored = stored(content);
        ContentStreamBuffer.Builder bufferBuilder = producer.builder();
        bufferBuilder.position(position);
        bufferBuilder.buffer(contentKey, stored, manifest);
        producer.produce(bufferBuilder);
        producer.publish(position);

        monitor.incrementPaginationDocumentCount();
        monitor.addPaginationDocumentSize(stored.length);
        monitor.updateLastPaginationDocumentWriteDuration(System.currentTimeMillis() - past);
    }

    @Override
    public void bufferPaginationEntryDocument(String topic, String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo, Map<String, Object> state) {
        long past = System.currentTimeMillis();
        byte[] stored = buffer(topic, position, contentKey, content, MetadataContent.ResourceType.ENTRY, httpRequestInfo, state);

        monitor.incrementEntryBufferCount();
        monitor.addEntryBufferSize(stored.length);
        monitor.updateLastEntryBufferWriteDuration(System.currentTimeMillis() - past);
    }

    @Override
    public void bufferDocument(String topic, String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo) {
        long past = System.currentTimeMillis();
        byte[] stored = buffer(topic, position, contentKey, content, MetadataContent.ResourceType.DOCUMENT, httpRequestInfo, new LinkedHashMap<>());

        monitor.incrementDocumentBufferCount();
        monitor.addDocumentBufferSize(stored.length);
        monitor.updateLastDocumentBufferWriteDuration(System.currentTimeMillis() - past);
    }

    // the checks first, in the order the contract gives them: the store is open and the topic has a name, the document
    // is whole, its state fits the manifest. Only then is the position's buffer made, so a refusal leaves nothing
    private byte[] buffer(String topic, String position, String contentKey, byte[] content, MetadataContent.ResourceType resourceType,
                          HttpRequestInfo httpRequestInfo, Map<String, Object> state) {
        ContentStreamProducer producer = contentStream().producer(topic);
        requireDocument(position, contentKey, content, httpRequestInfo);
        MetadataContent manifest = metadata(topic, position, contentKey, content, resourceType, httpRequestInfo, state);
        byte[] stored = stored(content);
        ContentStreamBuffer.Builder bufferBuilder = contentBuffers.computeIfAbsent(new ContentStateKey(topic, position), contentBuilder -> producer.builder());
        bufferBuilder.position(position).buffer(contentKey, stored, manifest);
        return stored;
    }

    private static void requireDocument(String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo) {
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(contentKey, "contentKey");
        Objects.requireNonNull(content, "content");
        Objects.requireNonNull(httpRequestInfo, "httpRequestInfo");
    }

    // content-length is the length the store was given, whatever it stores
    private static MetadataContent metadata(String topic, String position, String contentKey, byte[] content, MetadataContent.ResourceType resourceType,
                                            HttpRequestInfo httpRequestInfo, Map<String, Object> state) {
        return new MetadataContent.Builder()
                .resourceType(resourceType)
                .correlationId(httpRequestInfo.getCorrelationIds())
                .url(httpRequestInfo.getUrl())
                .statusCode(httpRequestInfo.getStatusCode())
                .topic(topic)
                .position(position)
                .contentKey(contentKey)
                .contentType(httpRequestInfo.getResponseHeaders().firstValue("content-type").orElseGet(() -> "application/octet-stream"))
                .contentLength(content.length)
                .requestDurationNanoTime(httpRequestInfo.getRequestDurationNanoSeconds())
                .requestHeaders(httpRequestInfo.getRequestHeaders())
                .responseHeaders(httpRequestInfo.getResponseHeaders())
                .state(state)
                .build();
    }

    @Override
    public void publish(String topic, String... positions) {
        long past = System.currentTimeMillis();
        ContentStreamProducer producer = contentStream().producer(topic);
        requireBuffered(topic, positions);
        for (String position : positions) {
            ContentStreamBuffer.Builder bufferBuilder = contentBuffers.remove(new ContentStateKey(topic, position));
            if (bufferBuilder == null) {
                throw new IllegalArgumentException(NOTHING_BUFFERED); // discarded since the check, by another thread
            }
            producer.produce(bufferBuilder);
            monitor.addPublishedBufferCount(bufferBuilder.keys().size() - 1); // subtract manifest buffer
            monitor.updateLastPublishedBufferCount(bufferBuilder.keys().size() - 1);
        }
        producer.publish(positions);

        monitor.updateLastSeen();
        monitor.addPublishedPositionCount(positions.length);
        monitor.updateLastPublishedPositionWriteDuration(System.currentTimeMillis() - past);
    }

    // a position with nothing buffered, or named twice, is refused before anything is written
    private void requireBuffered(String topic, String... positions) {
        Set<String> seen = new HashSet<>();
        for (String position : positions) {
            Objects.requireNonNull(position, "position");
            if (!seen.add(position) || !contentBuffers.containsKey(new ContentStateKey(topic, position))) {
                throw new IllegalArgumentException(NOTHING_BUFFERED);
            }
        }
    }

    @Override
    public void discard(String topic, String... positions) {
        for (String position : positions) {
            contentBuffers.remove(new ContentStateKey(topic, position));
        }
    }

    @Override
    public void discard(String topic) {
        contentBuffers.keySet().removeIf(key -> key.topic().equals(topic));
    }

    @Override
    public ContentStoreLimits limits() {
        return limits;
    }

    @Override
    public HealthContentStreamMonitor monitor() {
        return monitor;
    }

    @Override
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void closeTopic(String topic) {
        // not interruptibly: a stopped worker closes its topic in its finally, maybe on an interrupted thread, and
        // closing writes what the producer holds. The worker's pool has been shut down and its threads interrupted
        // before, so a publish that holds the lock ends soon
        Lock lock = topicLock(topic);
        lock.lock();
        try {
            contentStream().closeAndRemoveProducer(topic);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            contentStream().close();
        }
    }

    private Integer activePositionCount() {
        return contentBuffers.keySet().size();
    }

    private Integer activeBufferCount() {
        AtomicInteger bufferCount = new AtomicInteger();
        contentBuffers.values().forEach(bufferBuilder -> bufferCount.addAndGet(bufferBuilder.keys().size()));
        return bufferCount.get();
    }
}
