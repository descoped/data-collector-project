package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStateKey;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamProducer;
import io.descoped.dc.api.content.HealthContentStreamMonitor;
import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.api.content.MetadataContent;
import io.descoped.encryption.client.Algorithm;
import io.descoped.encryption.client.EncryptionClient;
import io.descoped.rawdata.api.RawdataClient;
import io.descoped.rawdata.api.spi.RawdataLimits;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.SecretKey;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.NoSuchAlgorithmException;
import java.security.spec.InvalidKeySpecException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * The content store {@code rawdata}: it buffers each position's documents and publishes them as one rawdata message,
 * encrypted when a key and a salt are given.
 */
public class RawdataClientContentStore implements ContentStore {

    private static final Logger LOG = LoggerFactory.getLogger(RawdataClientContentStore.class);

    private final HealthContentStreamMonitor monitor;
    private final RawdataClientContentStream contentStream;
    private final EncryptionClient encryptionClient;
    private final SecretKey secretKey;
    private final Map<ContentStateKey, ContentStreamBuffer.Builder> contentBuffers = new ConcurrentHashMap<>();
    private final Map<String, Lock> lockByTopic = new ConcurrentHashMap<>();
    private final AtomicBoolean closed = new AtomicBoolean(false);

    /**
     * Creates the store for a client with the default limits ({@link RawdataLimits#DEFAULT}); content is encrypted
     * when the key and the salt are given, and not encrypted when neither is. For a client configured with a lower
     * {@code rawdata.limits.max-publish-bytes}, use the constructor that takes the limits: with this one, a publish
     * over the client's limit is refused.
     *
     * @param client         the rawdata client
     * @param encryptionKey  the password the content key is derived from, or {@code null}
     * @param encryptionSalt the salt the content key is derived with, or {@code null}
     * @throws IllegalArgumentException if only one of the key and the salt is given, so content is never written in
     *                                  clear when encryption was meant
     */
    public RawdataClientContentStore(RawdataClient client, final char[] encryptionKey, final byte[] encryptionSalt) {
        this(client, encryptionKey, encryptionSalt, RawdataLimits.DEFAULT);
    }

    /**
     * Creates the store for a client with the given limits; content is encrypted when the key and the salt are given,
     * and not encrypted when neither is.
     *
     * @param client         the rawdata client
     * @param encryptionKey  the password the content key is derived from, or {@code null}
     * @param encryptionSalt the salt the content key is derived with, or {@code null}
     * @param limits         the client's limits, as its provider is configured ({@link RawdataLimits#of})
     * @throws IllegalArgumentException if only one of the key and the salt is given, so content is never written in
     *                                  clear when encryption was meant
     */
    public RawdataClientContentStore(RawdataClient client, final char[] encryptionKey, final byte[] encryptionSalt, RawdataLimits limits) {
        this.encryptionClient = new EncryptionClient(Algorithm.AES256);

        boolean hasKey = encryptionKey != null && encryptionKey.length > 0;
        boolean hasSalt = encryptionSalt != null && encryptionSalt.length > 0;
        if (hasKey != hasSalt) {
            throw new IllegalArgumentException("Encryption needs both a key and a salt");
        }
        this.secretKey = hasKey ? deriveKey(encryptionClient, encryptionKey, encryptionSalt) : null;

        this.contentStream = new RawdataClientContentStream(client, this::tryEncryptContent, limits);
        this.monitor = new HealthContentStreamMonitor(this::isClosed, this::activePositionCount, this::activeBufferCount);

    }

    private byte[] tryEncryptContent(byte[] content) {
        if (secretKey != null) {
            return encryptionClient.encrypt(secretKey, content);
        }
        return content;
    }

    @Override
    public void lock(String topic) {
        Lock lock = topicLock(topic);
        try {
            lock.lockInterruptibly();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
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
    public ContentStream contentStream() {
        return contentStream;
    }

    @Override
    public String lastPosition(String topic) {
        return contentStream.lastPosition(topic);
    }

    @Override
    public Set<String> contentKeys(String topic, String position) {
        ContentStreamBuffer.Builder builder = contentBuffers.get(new ContentStateKey(topic, position));
        return (builder == null ? new HashSet<>() : builder.keys());
    }

    @Override
    public void addPaginationDocument(String topic, String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo) {
        long past = System.currentTimeMillis();
        String paginationDocumentTopic = topic + "-pages";
        ContentStreamProducer producer = contentStream.producer(paginationDocumentTopic);
        ContentStreamBuffer.Builder bufferBuilder = producer.builder();

        bufferBuilder.position(position);

        MetadataContent manifest = getMetadataContent(paginationDocumentTopic, position, contentKey, content, MetadataContent.ResourceType.PAGE, httpRequestInfo, new LinkedHashMap<>());

        content = tryEncryptContent(content);

        bufferBuilder.buffer(contentKey, content, manifest);
        producer.produce(bufferBuilder);

        producer.publish(position);

        monitor.incrementPaginationDocumentCount();
        monitor.addPaginationDocumentSize(content.length);
        monitor.updateLastPaginationDocumentWriteDuration(System.currentTimeMillis() - past);
    }

    @Override
    public void bufferPaginationEntryDocument(String topic, String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo, Map<String, Object> state) {
        long past = System.currentTimeMillis();
        ContentStreamProducer producer = contentStream.producer(topic);
        ContentStreamBuffer.Builder bufferBuilder = contentBuffers.computeIfAbsent(new ContentStateKey(topic, position), contentBuilder -> producer.builder());
        MetadataContent manifest = getMetadataContent(topic, position, contentKey, content, MetadataContent.ResourceType.ENTRY, httpRequestInfo, state);

        content = tryEncryptContent(content);

        bufferBuilder.position(position).buffer(contentKey, content, manifest);

        monitor.incrementEntryBufferCount();
        monitor.addEntryBufferSize(content.length);
        monitor.updateLastEntryBufferWriteDuration(System.currentTimeMillis() - past);
    }

    @Override
    public void bufferDocument(String topic, String position, String contentKey, byte[] content, HttpRequestInfo httpRequestInfo) {
        long past = System.currentTimeMillis();
        ContentStreamProducer producer = contentStream.producer(topic);
        ContentStreamBuffer.Builder bufferBuilder = contentBuffers.computeIfAbsent(new ContentStateKey(topic, position), contentBuilder -> producer.builder());
        MetadataContent manifest = getMetadataContent(topic, position, contentKey, content, MetadataContent.ResourceType.DOCUMENT, httpRequestInfo, new LinkedHashMap<>());

        content = tryEncryptContent(content);

        bufferBuilder.position(position).buffer(contentKey, content, manifest);

        monitor.incrementDocumentBufferCount();
        monitor.addDocumentBufferSize(content.length);
        monitor.updateLastDocumentBufferWriteDuration(System.currentTimeMillis() - past);
    }

    @Override
    public void publish(String topic, String... positions) {
        long past = System.currentTimeMillis();
        ContentStreamProducer producer = contentStream.producer(topic);
        for (String position : positions) {
            ContentStateKey contentStateKey = new ContentStateKey(topic, position);
            ContentStreamBuffer.Builder bufferBuilder = contentBuffers.computeIfAbsent(contentStateKey, contentBuilder -> producer.builder());

            producer.produce(bufferBuilder);
            monitor.addPublishedBufferCount(bufferBuilder.keys().size() - 1); // subtract manifest buffer
            monitor.updateLastPublishedBufferCount(bufferBuilder.keys().size() - 1);
            contentBuffers.remove(contentStateKey);
        }
        producer.publish(positions);

        monitor.updateLastSeen();
        monitor.addPublishedPositionCount(positions.length);
        monitor.updateLastPublishedPositionWriteDuration(System.currentTimeMillis() - past);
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
    public HealthContentStreamMonitor monitor() {
        return monitor;
    }

    MetadataContent getMetadataContent(String topic, String position, String contentKey, byte[] content, MetadataContent.ResourceType resourceType, HttpRequestInfo httpRequestInfo, Map<String, Object> state) {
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
    public boolean isClosed() {
        return closed.get();
    }

    @Override
    public void closeTopic(String topic) {
        // not interruptibly: a stopped worker closes its topic in its finally, maybe on an interrupted thread, and
        // closing uploads what the producer holds (rawdata-client 3.2 closes on an interrupted thread). The worker's
        // pool has been shut down and its threads interrupted before, so a publish that holds the lock ends soon
        Lock lock = topicLock(topic);
        lock.lock();
        try {
            contentStream.closeAndRemoveProducer(topic);
        } finally {
            lock.unlock();
        }
    }

    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            contentStream.close();
            LOG.debug("Closed content stream!");
        }
    }

    Integer activePositionCount() {
        return contentBuffers.keySet().size();
    }

    Integer activeBufferCount() {
        AtomicInteger bufferCount = new AtomicInteger();
        contentBuffers.values().forEach(bufferBuilder -> bufferCount.addAndGet(bufferBuilder.keys().size()));
        return bufferCount.get();
    }

    /*
     * The key derivation of encryption-util 2.0.1, so the same password and salt give the same key as before:
     * PBKDF2-HMAC-SHA256, 65 536 iterations, a 256-bit AES key, a salt of any length. encryption-util 3 derives keys
     * with these iterations too (LEGACY_PBKDF2_ITERATIONS) but refuses salts shorter than 16 bytes, so the key is
     * derived here and imported.
     */
    static SecretKey deriveKey(EncryptionClient encryptionClient, char[] password, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(password, salt, EncryptionClient.LEGACY_PBKDF2_ITERATIONS, encryptionClient.algorithm().getKeySize());
        byte[] encoded = null;
        try {
            encoded = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
            return encryptionClient.importKey(encoded);
        } catch (NoSuchAlgorithmException | InvalidKeySpecException e) {
            throw new IllegalStateException("Cannot derive the content encryption key", e);
        } finally {
            spec.clearPassword();
            if (encoded != null) {
                Arrays.fill(encoded, (byte) 0);
            }
        }
    }
}
