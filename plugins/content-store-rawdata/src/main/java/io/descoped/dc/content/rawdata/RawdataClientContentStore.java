package io.descoped.dc.content.rawdata;

import io.descoped.dc.api.content.BufferingContentStore;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStream;
import io.descoped.rawdata.api.RawdataClient;
import io.descoped.rawdata.api.RawdataTopics;
import io.descoped.rawdata.api.spi.RawdataLimits;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The content store {@code rawdata}: it buffers each position's documents and publishes them as one rawdata message,
 * encrypted when it is given keys ({@link ContentKeys}), each content bound to its place. The keys are closed with the
 * store. What it does as every content store does is in {@link BufferingContentStore}.
 */
public class RawdataClientContentStore extends BufferingContentStore {

    private static final Logger LOG = LoggerFactory.getLogger(RawdataClientContentStore.class);

    private final RawdataClientContentStream contentStream;
    // null when the store does not encrypt
    private final ContentKeys keys;

    /**
     * Creates a store that does not encrypt, for a client with the default limits ({@link RawdataLimits#DEFAULT}).
     * For a client configured with a lower {@code rawdata.limits.max-publish-bytes}, use the constructor that takes
     * the limits: with this one, a publish over the client's limit is refused.
     *
     * @param client the rawdata client
     */
    public RawdataClientContentStore(RawdataClient client) {
        this(client, RawdataLimits.DEFAULT, null);
    }

    /**
     * Creates the store for a client with the given limits; content is encrypted when keys are given.
     *
     * @param client the rawdata client
     * @param limits the client's limits, as its provider is configured ({@link RawdataLimits#of})
     * @param keys   the keys that encrypt the content, which the store owns and closes; {@code null} for none
     */
    public RawdataClientContentStore(RawdataClient client, RawdataLimits limits, ContentKeys keys) {
        super(new ContentStoreLimits(limits.maxPositionBytes(), limits.maxPublishBytes()));
        this.keys = keys;
        try {
            this.contentStream = new RawdataClientContentStream(client, keys, limits);
        } catch (RuntimeException | Error e) {
            if (keys != null) {
                // wipes the keys of a store that was not made
                keys.close();
            }
            throw e;
        }
    }

    // the names the rawdata client takes
    @Override
    public boolean isTopic(String topic) {
        return RawdataTopics.isValid(topic);
    }

    @Override
    public String requireTopic(String topic) {
        return RawdataTopics.requireValid(topic);
    }

    /**
     * {@inheritDoc}
     *
     * @return the content encrypted and bound to its place, when the store has keys; the content otherwise
     */
    @Override
    protected byte[] stored(String topic, String position, String contentKey, byte[] content) {
        return keys == null ? content : keys.encrypt(topic, position, contentKey, content);
    }

    /**
     * {@inheritDoc}
     *
     * @return the content decrypted, when the store has keys; the content otherwise
     */
    @Override
    protected byte[] given(String topic, String position, String contentKey, byte[] stored) {
        return keys == null ? stored : keys.decrypt(topic, position, contentKey, stored);
    }

    @Override
    public boolean encrypted() {
        return keys != null;
    }

    @Override
    public ContentStream contentStream() {
        return contentStream;
    }

    @Override
    public void close() {
        boolean open = !isClosed();
        super.close();
        if (open && keys != null) {
            // wipes the keys
            keys.close();
        }
        if (open) {
            LOG.debug("Closed content stream!");
        }
    }
}
