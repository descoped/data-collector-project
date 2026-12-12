package io.descoped.dc.content.rawdata;

import io.descoped.encryption.client.DecryptionException;
import io.descoped.encryption.client.EncryptionClient;
import io.descoped.safe.Secret;
import io.descoped.safe.SecretMemory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The keys of an encrypting store: each content is encrypted with the newest key, which its ciphertext names, and
 * bound to its place, so it decrypts only at that place and only with that key; one that names a key the store does
 * not have is refused, never tried with another; a copy is encrypted again for the topic it goes to.
 */
class ContentKeysTest {

    static final Map<String, String> MEMORY = Map.of("safe.memory.lock", "preferred");
    static final byte[] CONTENT = "the content of a document".getBytes(StandardCharsets.UTF_8);

    static SecretMemory memory;
    static Secret older;
    static Secret newer;

    @BeforeAll
    static void keys() {
        memory = SecretMemory.create(MEMORY);
        older = memory.fromBytes(key(1));
        newer = memory.fromBytes(key(2));
    }

    @AfterAll
    static void close() {
        memory.close();
    }

    static byte[] key(int fill) {
        byte[] key = new byte[EncryptionClient.KEY_LENGTH];
        Arrays.fill(key, (byte) fill);
        return key;
    }

    static ContentKeys of(String id, Secret key) {
        return ContentKeys.of(MEMORY, Map.of(id, key));
    }

    // newest first: the first writes, both read
    static ContentKeys both() {
        Map<String, Secret> keys = new LinkedHashMap<>();
        keys.put("dc-2026-12", newer);
        keys.put("dc-2026-06", older);
        return ContentKeys.of(MEMORY, keys);
    }

    @Test
    void thatAContentDecryptsAtItsPlace() {
        try (ContentKeys keys = of("dc-2026-06", older)) {
            byte[] stored = keys.encrypt("topic", "1", "entry", CONTENT);
            assertFalse(new String(stored, StandardCharsets.ISO_8859_1).contains("the content"), "stored in clear");
            assertArrayEquals(CONTENT, keys.decrypt("topic", "1", "entry", stored));
        }
    }

    // a ciphertext moved to another topic, position or name does not decrypt
    @Test
    void thatAContentMovedToAnotherPlaceDoesNotDecrypt() {
        try (ContentKeys keys = of("dc-2026-06", older)) {
            byte[] stored = keys.encrypt("topic", "1", "entry", CONTENT);
            assertThrows(DecryptionException.class, () -> keys.decrypt("other", "1", "entry", stored));
            assertThrows(DecryptionException.class, () -> keys.decrypt("topic", "2", "entry", stored));
            assertThrows(DecryptionException.class, () -> keys.decrypt("topic", "1", "manifest.json", stored));
            assertThrows(DecryptionException.class, () -> keys.decrypt("topic-pages", "1", "entry", stored));
        }
    }

    // each part has its length before it, so moving a character from one part to the next is another place
    @Test
    void thatNoTwoPlacesHaveTheSameBytes() {
        assertFalse(Arrays.equals(ContentKeys.place("ab", "c", "d"), ContentKeys.place("a", "bc", "d")));
        assertFalse(Arrays.equals(ContentKeys.place("a", "b", "cd"), ContentKeys.place("a", "bc", "d")));
        assertArrayEquals(ContentKeys.place("a", "b", "c"), ContentKeys.place("a", "b", "c"));
    }

    @Test
    void thatAChangedCiphertextDoesNotDecrypt() {
        try (ContentKeys keys = of("dc-2026-06", older)) {
            byte[] stored = keys.encrypt("topic", "1", "entry", CONTENT);
            byte[] changed = stored.clone();
            changed[changed.length - 1] ^= 1;
            assertThrows(DecryptionException.class, () -> keys.decrypt("topic", "1", "entry", changed));
        }
    }

    // the newest key writes and its ciphertext names it; what the older key wrote is still read
    @Test
    void thatTheNewestKeyWritesAndTheOlderStillReads() {
        byte[] byOlder;
        try (ContentKeys keys = of("dc-2026-06", older)) {
            byOlder = keys.encrypt("topic", "1", "entry", CONTENT);
        }
        try (ContentKeys keys = both()) {
            assertEquals("dc-2026-12", keys.writeId());
            byte[] byNewer = keys.encrypt("topic", "2", "entry", CONTENT);
            assertEquals("dc-2026-12", new String(EncryptionClient.keyId(byNewer), StandardCharsets.UTF_8));
            assertEquals("dc-2026-06", new String(EncryptionClient.keyId(byOlder), StandardCharsets.UTF_8));
            assertArrayEquals(CONTENT, keys.decrypt("topic", "1", "entry", byOlder));
            assertArrayEquals(CONTENT, keys.decrypt("topic", "2", "entry", byNewer));
        }
    }

    // a ciphertext that names a key the store does not have is refused by the key's name, and no other key is tried
    @Test
    void thatAContentOfAKeyNotListedIsRefused() {
        byte[] byOlder;
        try (ContentKeys keys = of("dc-2026-06", older)) {
            byOlder = keys.encrypt("topic", "1", "entry", CONTENT);
        }
        // the same key under another name: were it tried, the content would decrypt
        try (ContentKeys keys = of("dc-2026-12", older)) {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> keys.decrypt("topic", "1", "entry", byOlder));
            assertEquals("The content of topic at 1 was encrypted with the key dc-2026-06, which"
                    + " data.collector.content.rawdata.encryption.keys does not list", e.getMessage());
        }
    }

    // an id read from a ciphertext is shown only when it could be a key's name
    @Test
    void thatAnIdThatCouldNotBeANameIsNotShown() {
        byte[] stored;
        try (ContentKeys keys = of("line\nbreak", older)) {
            stored = keys.encrypt("topic", "1", "entry", CONTENT);
        }
        try (ContentKeys keys = of("dc-2026-12", newer)) {
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> keys.decrypt("topic", "1", "entry", stored));
            assertEquals("The content of topic at 1 was encrypted with a key, which data.collector.content.rawdata.encryption.keys does not"
                    + " list", e.getMessage());
        }
    }

    // a copy to another topic is encrypted again for it, with the newest key: it reads there, and no more at the first
    @Test
    void thatACopyIsEncryptedAgainForItsTopic() {
        byte[] byOlder;
        try (ContentKeys keys = of("dc-2026-06", older)) {
            byOlder = keys.encrypt("source", "1", "entry", CONTENT);
        }
        try (ContentKeys keys = both()) {
            byte[] copied = keys.reencrypt("source", "target", "1", "entry", byOlder);
            assertEquals("dc-2026-12", new String(EncryptionClient.keyId(copied), StandardCharsets.UTF_8));
            assertArrayEquals(CONTENT, keys.decrypt("target", "1", "entry", copied));
            assertThrows(DecryptionException.class, () -> keys.decrypt("source", "1", "entry", copied));
        }
    }

    // a key given as Base64 text is the same key as its bytes; a final LF or CRLF is left out
    @Test
    void thatAKeyAsBase64IsTheSameKey() {
        String text = Base64.getEncoder().encodeToString(key(1));
        byte[] byBytes;
        try (ContentKeys keys = of("k", older)) {
            byBytes = keys.encrypt("topic", "1", "entry", CONTENT);
        }
        for (String given : new String[]{text, text + "\n", text + "\r\n"}) {
            try (Secret encoded = memory.fromBytes(given.getBytes(StandardCharsets.US_ASCII));
                 ContentKeys keys = of("k", encoded)) {
                assertArrayEquals(CONTENT, keys.decrypt("topic", "1", "entry", byBytes));
            }
        }
    }

    @Test
    void thatKeysThatAreNotKeysAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> ContentKeys.of(MEMORY, Map.of()));
        try (Secret short31 = memory.fromBytes(new byte[31])) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> of("k", short31));
            assertEquals("The content key k is not 32 bytes, or 44 characters of Base64 of 32 bytes", e.getMessage());
        }
        assertThrows(IllegalArgumentException.class, () -> of("", older));
        String tooLong = "x".repeat(ContentKeys.MAX_ID_BYTES + 1);
        assertThrows(IllegalArgumentException.class, () -> of(tooLong, older));
        try (ContentKeys keys = of("x".repeat(ContentKeys.MAX_ID_BYTES), older)) {
            assertEquals(ContentKeys.MAX_ID_BYTES, keys.writeId().length());
        }
    }

    // the store's threads encrypt and decrypt at once, each content at a place of its own
    @Test
    void thatThreadsEncryptAndDecryptAtOnce() throws Exception {
        try (ContentKeys keys = both(); ExecutorService threads = Executors.newFixedThreadPool(8)) {
            List<Future<?>> done = new ArrayList<>();
            for (int thread = 0; thread < 8; thread++) {
                String topic = "topic-" + thread;
                done.add(threads.submit(() -> {
                    for (int i = 0; i < 200; i++) {
                        String position = Integer.toString(i);
                        byte[] content = (topic + " " + position).getBytes(StandardCharsets.UTF_8);
                        byte[] stored = keys.encrypt(topic, position, "entry", content);
                        assertArrayEquals(content, keys.decrypt(topic, position, "entry", stored));
                    }
                }));
            }
            for (Future<?> each : done) {
                each.get();
            }
        }
    }

    // the keys are copies of their own: closing what they were given leaves them working
    @Test
    void thatTheKeysAreCopiesOfTheirOwn() {
        SecretMemory own = SecretMemory.create(MEMORY);
        ContentKeys keys;
        try (own) {
            keys = of("k", own.fromBytes(key(3)));
        }
        try (keys) {
            byte[] stored = keys.encrypt("topic", "1", "entry", CONTENT);
            assertArrayEquals(CONTENT, keys.decrypt("topic", "1", "entry", stored));
        }
    }
}
