package io.descoped.dc.api.content;

import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.ids.TimeOrderedIds;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What every content store does the same way: it buffers the documents of a position until the position is
 * published, checks what it is given, counts it, and hands a published position to its content stream. A content
 * store provider extends it and says what its {@link #contentStream() stream} is and, if it changes the content on
 * the way to the stream, how ({@link #stored}). The rules it keeps are those of {@link ContentStore}.
 */
public abstract class BufferingContentStore implements ContentStore {

    private static final String PAGES_SUFFIX = "-pages";
    private static final String POSITION = "position";
    private static final String CONTENT_KEY = "contentKey";
    private static final String CONTENT = "content";
    // how long a read of a topic waits for each message
    private static final int READ_WAIT_SECONDS = 60;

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
     * What the store hands to its stream for a content, at its place: the topic it goes to (the pages topic for a
     * page), its position and its name in the message. A store that encrypts overrides it, and may bind the content to
     * its place.
     *
     * @param topic      the topic the content is stored to
     * @param position   its position
     * @param contentKey its name in the message
     * @param content    the content as the store was given it
     * @return the content as it is stored: the same by default
     */
    protected byte[] stored(String topic, String position, String contentKey, byte[] content) {
        return content;
    }

    /**
     * What the store was given for a content its stream holds at a place: the inverse of {@link #stored}, for the same
     * place. A store that encrypts overrides it.
     *
     * @param topic      the topic the content is read from
     * @param position   its position
     * @param contentKey its name in the message
     * @param stored     the content as its stream holds it
     * @return the content as the store was given it: the same by default
     */
    protected byte[] given(String topic, String position, String contentKey, byte[] stored) {
        return stored;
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
    public void addPaginationDocument(String topic, String position, String recordKey, byte[] recordContent,
                                      String contentKey, byte[] content, FetchInfo fetchInfo) {
        long past = System.currentTimeMillis();
        requireOpen();
        String paginationDocumentTopic = requireTopic(requireTopic(topic) + PAGES_SUFFIX);
        Objects.requireNonNull(position, POSITION);
        if (recordKey == null && recordContent == null) {
            Objects.requireNonNull(contentKey, CONTENT_KEY);
            Objects.requireNonNull(content, CONTENT);
            requireNotTheManifest(contentKey);
        } else {
            Objects.requireNonNull(recordKey, "recordKey");
            Objects.requireNonNull(recordContent, "recordContent");
            requireNotTheManifest(recordKey);
            if (contentKey != null || content != null) {
                Objects.requireNonNull(contentKey, CONTENT_KEY);
                Objects.requireNonNull(content, CONTENT);
                requireNotTheManifest(contentKey);
                if (recordKey.equals(contentKey)) {
                    throw new IllegalArgumentException("A record and a document of one message have the same key: "
                            + recordKey);
                }
            }
        }
        ContentStreamProducer producer = contentStream().producer(paginationDocumentTopic);
        ContentStreamBuffer.Builder bufferBuilder = producer.builder();
        bufferBuilder.position(position);
        int size = 0;
        if (recordKey != null) {
            byte[] storedRecord = stored(paginationDocumentTopic, position, recordKey, recordContent);
            bufferBuilder.buffer(recordKey, storedRecord, metadata(paginationDocumentTopic, position, recordKey,
                    recordContent, MetadataContent.ResourceType.RECORD, null, new LinkedHashMap<>()));
            size += storedRecord.length;
        }
        if (contentKey != null) {
            byte[] stored = stored(paginationDocumentTopic, position, contentKey, content);
            bufferBuilder.buffer(contentKey, stored, metadata(paginationDocumentTopic, position, contentKey, content,
                    fetchInfo == null ? MetadataContent.ResourceType.RECORD : MetadataContent.ResourceType.PAGE,
                    fetchInfo, new LinkedHashMap<>()));
            size += stored.length;
        }
        producer.produce(bufferBuilder);
        producer.publish(position);

        monitor.incrementPaginationDocumentCount();
        monitor.addPaginationDocumentSize(size);
        monitor.updateLastPaginationDocumentWriteDuration(System.currentTimeMillis() - past);
    }

    @Override
    public void bufferPaginationEntryDocument(String topic, String position, String contentKey, byte[] content, FetchInfo fetchInfo, Map<String, Object> state) {
        long past = System.currentTimeMillis();
        Objects.requireNonNull(fetchInfo, "fetchInfo");
        byte[] stored = buffer(topic, position, contentKey, content, MetadataContent.ResourceType.ENTRY, fetchInfo, state);

        monitor.incrementEntryBufferCount();
        monitor.addEntryBufferSize(stored.length);
        monitor.updateLastEntryBufferWriteDuration(System.currentTimeMillis() - past);
    }

    @Override
    public void bufferDocument(String topic, String position, String contentKey, byte[] content, FetchInfo fetchInfo) {
        long past = System.currentTimeMillis();
        byte[] stored = buffer(topic, position, contentKey, content, fetchInfo == null
                ? MetadataContent.ResourceType.RECORD : MetadataContent.ResourceType.DOCUMENT, fetchInfo, new LinkedHashMap<>());

        monitor.incrementDocumentBufferCount();
        monitor.addDocumentBufferSize(stored.length);
        monitor.updateLastDocumentBufferWriteDuration(System.currentTimeMillis() - past);
    }

    // the checks first, in the order the contract gives them: the store is open and the topic has a name, the document
    // is whole, its state fits the manifest. Only then is the topic's producer opened and the position's buffer made,
    // so a refusal leaves nothing
    private byte[] buffer(String topic, String position, String contentKey, byte[] content, MetadataContent.ResourceType resourceType,
                          FetchInfo fetchInfo, Map<String, Object> state) {
        requireOpen();
        requireTopic(topic);
        requireDocument(position, contentKey, content);
        MetadataContent manifest = metadata(topic, position, contentKey, content, resourceType, fetchInfo, state);
        byte[] stored = stored(topic, position, contentKey, content);
        ContentStreamBuffer.Builder bufferBuilder = contentBuffers.computeIfAbsent(new ContentStateKey(topic, position),
                contentBuilder -> contentStream().producer(topic).builder());
        bufferBuilder.position(position).buffer(contentKey, stored, manifest);
        return stored;
    }

    private static void requireDocument(String position, String contentKey, byte[] content) {
        Objects.requireNonNull(position, POSITION);
        Objects.requireNonNull(contentKey, CONTENT_KEY);
        Objects.requireNonNull(content, CONTENT);
        requireNotTheManifest(contentKey);
    }

    // the store writes its manifest under this key at publish, so a document under it would be replaced, with no error
    private static void requireNotTheManifest(String contentKey) {
        if (MetadataContent.CONTENT_KEY.equals(contentKey)) {
            throw new IllegalArgumentException("The content key " + MetadataContent.CONTENT_KEY
                    + " is reserved by the store for the manifest of a position");
        }
    }

    // content-length is the length the store was given, whatever it stores; a fetch through http has its http-info, a
    // fetch through any other fetcher its fetch-info; a fetch that followed redirects has its final URL and their count.
    // A page or a document is the source's answer as it came, and has what is known of it; an entry is an item. A
    // record dc writes itself has no request: its topic, position, content key and length alone
    private static MetadataContent metadata(String topic, String position, String contentKey, byte[] content, MetadataContent.ResourceType resourceType,
                                            FetchInfo fetchInfo, Map<String, Object> state) {
        if (fetchInfo == null) {
            return new MetadataContent.Builder()
                    .resourceType(resourceType)
                    .topic(topic)
                    .position(position)
                    .contentKey(contentKey)
                    .contentLength(content.length)
                    .build();
        }
        MetadataContent.Builder builder = new MetadataContent.Builder()
                .resourceType(resourceType)
                .correlationId(fetchInfo.correlationIds())
                .url(fetchInfo.url());
        if (fetchInfo.redirects() > 0) {
            builder.redirected(fetchInfo.finalUrl(), fetchInfo.redirects());
        }
        if (fetchInfo.isHttp()) {
            builder.statusCode(fetchInfo.status().orElse(-1));
        } else {
            builder.fetchInfo(fetchInfo.fetcher(), fetchInfo.finalUrl(), fetchInfo.status(), fetchInfo.details());
        }
        builder.topic(topic)
                .position(position)
                .contentKey(contentKey)
                .contentType(fetchInfo.contentType())
                .contentLength(content.length)
                .requestDurationNanoTime(fetchInfo.durationNanoSeconds());
        if (resourceType != MetadataContent.ResourceType.ENTRY) {
            builder.document(fetchInfo.kind(), content.length, sha256(content), header(fetchInfo, "last-modified"),
                    header(fetchInfo, "etag"), header(fetchInfo, "content-encoding"));
        }
        if (fetchInfo.isHttp()) {
            builder.requestHeaders(fetchInfo.requestHeaders())
                    .responseHeaders(fetchInfo.responseHeaders());
        }
        return builder.state(state).build();
    }

    // the SHA-256 of the content as the store was given it, in hex
    private static String sha256(byte[] content) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }

    // the values of a header of the answer, comma separated, or null when it has none
    private static String header(FetchInfo fetchInfo, String name) {
        String values = fetchInfo.responseHeaders().entrySet().stream()
                .filter(header -> name.equalsIgnoreCase(header.getKey()))
                .flatMap(header -> header.getValue().stream())
                .collect(Collectors.joining(","));
        return values.isEmpty() ? null : values;
    }

    @Override
    public void read(String topic, String position, BiConsumer<String, Function<String, byte[]>> each)
            throws InterruptedException {
        requireOpen();
        requireTopic(topic);
        Objects.requireNonNull(position, POSITION);
        Objects.requireNonNull(each, "each");
        // one read of a topic at a time, and no publish to it meanwhile: the read sees the topic as it was closed
        Lock lock = topicLock(topic);
        lock.lockInterruptibly();
        try {
            readLocked(topic, position, each);
        } finally {
            lock.unlock();
        }
    }

    private void readLocked(String topic, String position, BiConsumer<String, Function<String, byte[]>> each)
            throws InterruptedException {
        // a store may show a topic's messages only once its producer is closed: the next write opens it again
        closeTopic(topic);
        requireMessages(topic);
        try (ContentStreamConsumer consumer = contentStream().consumer(topic)) {
            while (true) {
                ContentStreamBuffer message = consumer.receive(READ_WAIT_SECONDS, TimeUnit.SECONDS);
                if (message == null) {
                    throw new IllegalStateException("The topic " + topic + " cannot be read to the position: no"
                            + " message came within " + READ_WAIT_SECONDS + " seconds");
                }
                each.accept(message.position(), new Read(topic, message)::content);
                if (position.equals(message.position())) {
                    return;
                }
            }
        }
    }

    // a topic without a message, as every topic of a store that keeps nothing is, fails a read at once instead of after
    // the wait for a message that does not come
    private void requireMessages(String topic) {
        if (contentStream().lastMessage(topic) == null) {
            throw new IllegalStateException("The topic " + topic + " cannot be read: it has no message, and a store that"
                    + " stores no content never has one");
        }
    }

    @Override
    public boolean last(String topic, Consumer<StoredMessage> each) throws InterruptedException {
        requireOpen();
        requireTopic(topic);
        Objects.requireNonNull(each, "each");
        Lock lock = topicLock(topic);
        lock.lockInterruptibly();
        try {
            // a store may show a topic's messages only once its producer is closed: the next write opens it again
            closeTopic(topic);
            ContentStreamBuffer message = contentStream().lastMessage(topic);
            if (message == null) {
                return false;
            }
            each.accept(new Read(topic, message));
            return true;
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void read(String topic, UUID from, UUID to, Consumer<StoredMessage> each) throws InterruptedException {
        requireOpen();
        requireTopic(topic);
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(each, "each");
        if (from != null && TimeOrderedIds.ORDER.compare(to, from) < 0) {
            throw new IllegalArgumentException("The last message of a read is before the message it reads after");
        }
        if (to.equals(from)) {
            return;
        }
        Lock lock = topicLock(topic);
        lock.lockInterruptibly();
        try {
            readLocked(topic, from, to, each);
        } finally {
            lock.unlock();
        }
    }

    // from the first message after from, which the consumer seeks by the time its id holds, to the message to
    private void readLocked(String topic, UUID from, UUID to, Consumer<StoredMessage> each)
            throws InterruptedException {
        closeTopic(topic);
        requireMessages(topic);
        try (ContentStreamConsumer consumer = contentStream().consumer(topic)) {
            if (from != null) {
                consumer.seek(TimeOrderedIds.timestamp(from));
            }
            while (true) {
                ContentStreamBuffer message = consumer.receive(READ_WAIT_SECONDS, TimeUnit.SECONDS);
                if (message == null) {
                    throw new IllegalStateException("The topic " + topic + " cannot be read to the message: no"
                            + " message came within " + READ_WAIT_SECONDS + " seconds");
                }
                UUID id = message.id();
                if (from != null && TimeOrderedIds.ORDER.compare(id, from) <= 0) {
                    continue;
                }
                if (TimeOrderedIds.ORDER.compare(id, to) > 0) {
                    throw new IllegalStateException("The topic " + topic + " has no message with the id to read to");
                }
                each.accept(new Read(topic, message));
                if (id.equals(to)) {
                    return;
                }
            }
        }
    }

    @Override
    public boolean read(String topic, UUID after, int limit, Consumer<StoredMessage> each)
            throws InterruptedException {
        requireOpen();
        requireTopic(topic);
        Objects.requireNonNull(each, "each");
        if (limit < 1) {
            throw new IllegalArgumentException("A read returns at least one message");
        }
        // refused before anything is read, also when the topic is empty
        long from = after == null ? 0 : TimeOrderedIds.timestamp(after);
        Lock lock = topicLock(topic);
        lock.lockInterruptibly();
        try {
            closeTopic(topic);
            ContentStreamBuffer last = contentStream().lastMessage(topic);
            if (last == null || (after != null && TimeOrderedIds.ORDER.compare(after, last.id()) >= 0)) {
                return true;
            }
            try (ContentStreamConsumer consumer = contentStream().consumer(topic)) {
                if (after != null) {
                    consumer.seek(from);
                }
                int given = 0;
                while (given < limit) {
                    ContentStreamBuffer message = consumer.receive(READ_WAIT_SECONDS, TimeUnit.SECONDS);
                    if (message == null) {
                        throw new IllegalStateException("The topic " + topic + " cannot be read to its last message:"
                                + " no message came within " + READ_WAIT_SECONDS + " seconds");
                    }
                    if (after == null || TimeOrderedIds.ORDER.compare(message.id(), after) > 0) {
                        each.accept(new Read(topic, message));
                        given++;
                        if (message.id().equals(last.id())) {
                            return true;
                        }
                    }
                }
                return false;
            }
        } finally {
            lock.unlock();
        }
    }

    /**
     * {@inheritDoc} A store that overrides {@link #stored} to encrypt overrides this too.
     *
     * @return {@code false}
     */
    @Override
    public boolean encrypted() {
        return false;
    }

    // a message read back: its content as the store was given it
    private final class Read implements StoredMessage {
        private final String topic;
        private final ContentStreamBuffer message;

        Read(String topic, ContentStreamBuffer message) {
            this.topic = topic;
            this.message = message;
        }

        @Override
        public UUID id() {
            return message.id();
        }

        @Override
        public String position() {
            return message.position();
        }

        @Override
        public byte[] content(String contentKey) {
            byte[] content = message.get(contentKey);
            return content == null ? null : given(topic, message.position(), contentKey, content);
        }
    }

    @Override
    public void publish(String topic, String... positions) {
        long past = System.currentTimeMillis();
        requireOpen();
        requireTopic(topic);
        List<ContentStreamBuffer.Builder> buffers = takeBuffers(topic, positions);
        ContentStreamProducer producer = contentStream().producer(topic);
        for (ContentStreamBuffer.Builder bufferBuilder : buffers) {
            producer.produce(bufferBuilder);
            monitor.addPublishedBufferCount(bufferBuilder.keys().size() - 1); // subtract manifest buffer
            monitor.updateLastPublishedBufferCount(bufferBuilder.keys().size() - 1);
        }
        producer.publish(positions);

        monitor.updateLastSeen();
        monitor.addPublishedPositionCount(positions.length);
        monitor.updateLastPublishedPositionWriteDuration(System.currentTimeMillis() - past);
    }

    // takes the buffers of a publish out of the store, all or none: a position with nothing buffered (never
    // buffered, discarded by another thread, or named twice, so its buffer is already taken) puts back what was
    // taken and refuses the publish, before a producer is opened or anything is handed to one
    private List<ContentStreamBuffer.Builder> takeBuffers(String topic, String... positions) {
        for (String position : positions) {
            Objects.requireNonNull(position, POSITION);
        }
        List<ContentStreamBuffer.Builder> taken = new ArrayList<>(positions.length);
        for (String position : positions) {
            ContentStreamBuffer.Builder bufferBuilder = contentBuffers.remove(new ContentStateKey(topic, position));
            if (bufferBuilder == null) {
                for (int i = 0; i < taken.size(); i++) {
                    contentBuffers.putIfAbsent(new ContentStateKey(topic, positions[i]), taken.get(i));
                }
                throw new IllegalArgumentException("Nothing is buffered for a position of the publish, or it is named twice");
            }
            taken.add(bufferBuilder);
        }
        return taken;
    }

    private void requireOpen() {
        if (isClosed()) {
            throw new ClosedContentStreamException();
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
