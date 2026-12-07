package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.BufferingContentStore;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.ContentStream;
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

/**
 * The content store {@code rawdata}: it buffers each position's documents and publishes them as one rawdata message,
 * encrypted when a key and a salt are given. What it does as every content store does is in
 * {@link BufferingContentStore}.
 */
public class RawdataClientContentStore extends BufferingContentStore {

    private static final Logger LOG = LoggerFactory.getLogger(RawdataClientContentStore.class);

    private final RawdataClientContentStream contentStream;
    private final EncryptionClient encryptionClient;
    private final SecretKey secretKey;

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
        boolean hasKey = encryptionKey != null && encryptionKey.length > 0;
        boolean hasSalt = encryptionSalt != null && encryptionSalt.length > 0;
        if (hasKey != hasSalt) {
            throw new IllegalArgumentException("Encryption needs both a key and a salt");
        }
        super(new ContentStoreLimits(limits.maxPositionBytes(), limits.maxPublishBytes()));
        this.encryptionClient = new EncryptionClient(Algorithm.AES256);
        this.secretKey = hasKey ? deriveKey(encryptionClient, encryptionKey, encryptionSalt) : null;

        this.contentStream = new RawdataClientContentStream(client, this::tryEncryptContent, limits);
    }

    private byte[] tryEncryptContent(byte[] content) {
        if (secretKey != null) {
            return encryptionClient.encrypt(secretKey, content);
        }
        return content;
    }

    /**
     * {@inheritDoc}
     *
     * @return the content encrypted, when the store has a key; the content otherwise
     */
    @Override
    protected byte[] stored(byte[] content) {
        return tryEncryptContent(content);
    }

    /**
     * {@inheritDoc}
     *
     * @return the content decrypted, when the store has a key; the content otherwise
     */
    @Override
    protected byte[] given(byte[] stored) {
        return secretKey != null ? encryptionClient.decrypt(secretKey, stored) : stored;
    }

    @Override
    public ContentStream contentStream() {
        return contentStream;
    }

    @Override
    public void close() {
        boolean open = !isClosed();
        super.close();
        if (open) {
            LOG.debug("Closed content stream!");
        }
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
