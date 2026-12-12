package io.descoped.dc.content.rawdata;

import io.descoped.encryption.client.EncryptionClient;
import io.descoped.safe.Secret;
import io.descoped.safe.SecretBase64;
import io.descoped.safe.SecretMemory;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * The keys a {@code rawdata} store encrypts its content with, and the encryption itself: each content is encrypted
 * with the first key, which the ciphertext names by its id, and is bound to its place (the topic, the position and the
 * content's name), so a ciphertext moved to another place, or changed, does not decrypt. It is decrypted with the key
 * its ciphertext names, and a ciphertext that names a key the store does not have is refused, never tried with another.
 * <p>
 * The keys are held in guarded memory of the store's own (safe-buffers), closed with {@link #close()}. Each is 32 bytes,
 * given as they are or as 44 characters of Base64 (standard alphabet, one final line break allowed), which is decoded
 * in guarded memory.
 * <p>
 * Thread-safe: the store's threads encrypt and decrypt at once, as the encryption client and guarded memory allow.
 */
public final class ContentKeys implements AutoCloseable {

    // the longest key id the ciphertext's header holds
    static final int MAX_ID_BYTES = 64;
    // the length of a key given as Base64 text: 32 bytes, with one character of padding
    private static final int BASE64_LENGTH = 44;
    // the start of the associated data, so this binding cannot be taken for another use of the same key
    private static final byte[] PLACE = "dc content place 1".getBytes(StandardCharsets.UTF_8);
    // what a refusal shows of a key id it read from a ciphertext: only an id that could be a secret's name
    private static final Pattern SHOWN_ID = Pattern.compile("[A-Za-z0-9._/-]{1," + MAX_ID_BYTES + "}");

    private final SecretMemory memory;
    private final EncryptionClient client;
    // by id, in the order given: the first writes
    private final Map<String, Secret> keys;
    private final String writeId;
    private final byte[] writeIdBytes;

    private ContentKeys(SecretMemory memory, Map<String, Secret> keys) {
        this.memory = memory;
        this.client = new EncryptionClient(memory);
        this.keys = keys;
        this.writeId = keys.keySet().iterator().next();
        this.writeIdBytes = writeId.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Copies keys into guarded memory of their own. The given secrets are only read, and stay the caller's to close.
     *
     * @param memoryConfiguration the configuration of the guarded memory ({@code safe.memory.guard},
     *                            {@code safe.memory.lock})
     * @param keys                the keys by id, newest first: the first encrypts, every one decrypts; each 32 bytes,
     *                            or 44 characters of Base64 of 32 bytes and a final line break at most; an id is 1 to
     *                            64 bytes of UTF-8
     * @return the keys
     * @throws IllegalArgumentException if there is no key, an id is empty or too long, or a key is not 32 bytes; the
     *                                  message names the id, never the key
     */
    public static ContentKeys of(Map<String, String> memoryConfiguration, Map<String, Secret> keys) {
        Objects.requireNonNull(memoryConfiguration, "memoryConfiguration");
        Objects.requireNonNull(keys, "keys");
        if (keys.isEmpty()) {
            throw new IllegalArgumentException("Encryption needs at least one key");
        }
        for (String id : keys.keySet()) {
            int length = Objects.requireNonNull(id, "id").getBytes(StandardCharsets.UTF_8).length;
            if (length == 0 || length > MAX_ID_BYTES) {
                throw new IllegalArgumentException("A key's id is 1 to " + MAX_ID_BYTES + " bytes, not " + length);
            }
        }
        SecretMemory memory = SecretMemory.create(memoryConfiguration);
        Map<String, Secret> copies = new LinkedHashMap<>();
        try {
            keys.forEach((id, key) -> copies.put(id, copy(memory, id, Objects.requireNonNull(key, id))));
            return new ContentKeys(memory, copies);
        } catch (RuntimeException | Error e) {
            // wipes the keys copied so far
            memory.close();
            throw e;
        }
    }

    // the key as it is, or decoded from Base64 (a final line break, as a file written by a tool ends with, left out),
    // in the keys' own memory; nothing of it passes the heap
    private static Secret copy(SecretMemory memory, String id, Secret key) {
        return key.withSegment(given -> {
            if (given.byteSize() == EncryptionClient.KEY_LENGTH) {
                return memory.allocate(EncryptionClient.KEY_LENGTH,
                        out -> MemorySegment.copy(given, 0, out, 0, EncryptionClient.KEY_LENGTH));
            }
            MemorySegment text = given.asSlice(0, withoutFinalLineBreak(given));
            if (text.byteSize() != BASE64_LENGTH) {
                throw notAKey(id);
            }
            try {
                if (SecretBase64.decodedLength(text) != EncryptionClient.KEY_LENGTH) {
                    throw notAKey(id);
                }
                return memory.allocate(EncryptionClient.KEY_LENGTH,
                        out -> SecretBase64.decode(text, SecretBase64.Alphabet.STANDARD, out));
            } catch (IllegalArgumentException _) {
                // the decoder's refusal names no character; this one names the key's id alone
                throw notAKey(id);
            }
        });
    }

    // the length without one final LF or CRLF
    private static long withoutFinalLineBreak(MemorySegment text) {
        long length = text.byteSize();
        if (length > 0 && text.get(ValueLayout.JAVA_BYTE, length - 1) == '\n') {
            length--;
            if (length > 0 && text.get(ValueLayout.JAVA_BYTE, length - 1) == '\r') {
                length--;
            }
        }
        return length;
    }

    private static IllegalArgumentException notAKey(String id) {
        return new IllegalArgumentException("The content key " + id + " is not 32 bytes, or 44 characters of Base64 of"
                + " 32 bytes");
    }

    /**
     * The id of the key that encrypts.
     *
     * @return the first key's id
     */
    public String writeId() {
        return writeId;
    }

    /**
     * Encrypts a content with the first key, bound to its place.
     *
     * @param topic      the topic the content is stored to
     * @param position   its position
     * @param contentKey its name in the message
     * @param content    the content
     * @return the ciphertext, which names the key
     */
    public byte[] encrypt(String topic, String position, String contentKey, byte[] content) {
        return client.encrypt(keys.get(writeId), writeIdBytes, MemorySegment.ofArray(content),
                place(topic, position, contentKey));
    }

    /**
     * Decrypts a content with the key its ciphertext names, and checks that it belongs to the place.
     *
     * @param topic      the topic the content is read from
     * @param position   its position
     * @param contentKey its name in the message
     * @param stored     the ciphertext
     * @return the content
     * @throws IllegalStateException if the ciphertext names a key that is not among the keys; nothing is decrypted
     * @throws io.descoped.encryption.client.DecryptionException if the ciphertext is not one, was changed, or belongs
     *                                                           to another place
     */
    public byte[] decrypt(String topic, String position, String contentKey, byte[] stored) {
        Secret key = keyOf(topic, position, stored);
        byte[] content = new byte[EncryptionClient.plaintextLength(stored)];
        // the content is not a secret: it is decrypted into the array given back, not into guarded memory, whose
        // locked pages a large document could exhaust
        client.decryptInto(key, stored, place(topic, position, contentKey), MemorySegment.ofArray(content));
        return content;
    }

    /**
     * Decrypts a content from the place it was stored at and encrypts it again, with the first key, for another
     * place: a copy of a topic to another keeps its content readable there.
     *
     * @param fromTopic  the topic the content was stored to
     * @param toTopic    the topic it is copied to
     * @param position   its position, the same in both
     * @param contentKey its name in the message, the same in both
     * @param stored     the ciphertext of the first place
     * @return the ciphertext of the second
     */
    public byte[] reencrypt(String fromTopic, String toTopic, String position, String contentKey, byte[] stored) {
        return encrypt(toTopic, position, contentKey, decrypt(fromTopic, position, contentKey, stored));
    }

    // the key the ciphertext names; one the store does not have refuses it, named only when it could be a key's name
    private Secret keyOf(String topic, String position, byte[] stored) {
        String id = new String(EncryptionClient.keyId(stored), StandardCharsets.UTF_8);
        Secret key = keys.get(id);
        if (key == null) {
            throw new IllegalStateException("The content of " + topic + " at " + position + " was encrypted with "
                    + (SHOWN_ID.matcher(id).matches() ? "the key " + id : "a key")
                    + ", which data.collector.content.rawdata.encryption.keys does not list");
        }
        return key;
    }

    // the associated data: a label, then each part with its length before it, so no two places give the same bytes
    static byte[] place(String topic, String position, String contentKey) {
        byte[][] parts = {PLACE, utf8(topic, "topic"), utf8(position, "position"), utf8(contentKey, "contentKey")};
        int length = 0;
        for (byte[] part : parts) {
            length += Integer.BYTES + part.length;
        }
        ByteBuffer place = ByteBuffer.allocate(length);
        for (byte[] part : parts) {
            place.putInt(part.length).put(part);
        }
        return place.array();
    }

    private static byte[] utf8(String value, String name) {
        return Objects.requireNonNull(value, name).getBytes(StandardCharsets.UTF_8);
    }

    /**
     * Wipes the keys.
     */
    @Override
    public void close() {
        memory.close();
    }

    @Override
    public String toString() {
        return "ContentKeys[" + String.join(", ", keys.keySet()) + "]";
    }
}
