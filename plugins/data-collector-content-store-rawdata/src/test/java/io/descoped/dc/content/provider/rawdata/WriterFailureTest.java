package io.descoped.dc.content.provider.rawdata;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStreamProducer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeFalse;

/*
 * A topic whose writer fails, as on a full disk: its buffer folder is made read-only, so the window that is full cannot
 * be sealed. The publish that met it fails, the producer leaves the stream, and while the folder stays read-only the
 * topic's next producer fails the same way. Once it is writable again, the topic's next producer is a new one, whose
 * writer uploads what the failed one left on disk before it is given: the topic then holds what was uploaded before,
 * what was recovered and what is published after, each once, in order, and its last position is the client's again.
 * Another topic of the same store publishes through it all with the producer it had.
 */
class WriterFailureTest {

    static final String FAILING = "failing";
    static final String OTHER = "other";
    // the size at which a window is sealed; a large message fills one
    static final int WINDOW_BYTES = 4000;

    @TempDir
    Path folder;

    @Test
    void thatATopicWritesAgainWithANewProducerOnceItsDiskWorks() throws Exception {
        Path temp = Files.createDirectories(folder.resolve("temp"));
        try (ContentStore store = store(temp)) {
            ContentStreamProducer other = store.contentStream().producer(OTHER);
            publish(store, FAILING, "a", large(1)); // a window of its own: sealed and uploaded
            awaitUploaded(store, temp, "a");
            publish(store, FAILING, "b", small("b")); // opens the next window, and stays on disk
            publish(store, OTHER, "x1", small("x1"));
            ContentStreamProducer failing = store.contentStream().producer(FAILING);

            Path topicFolder = temp.resolve(FAILING);
            assertTrue(topicFolder.toFile().setWritable(false));
            try {
                // skipped only where the user writes to read-only folders (root, as in some containers): GitHub's
                // runners and a developer's machine run it
                assumeFalse(Files.isWritable(topicFolder), "this user writes to read-only folders");
                // c fills the window, which cannot be sealed: the writer fails, with c's block on disk
                byte[] c = large(2);
                RuntimeException failed = assertThrows(RuntimeException.class,
                        () -> publish(store, FAILING, "c", c));
                assertTrue(String.valueOf(failed.getMessage()).contains(FAILING), failed.getMessage());
                assertTrue(((RawdataClientContentStreamProducer) failing).isClosed(), "the failed producer is closed");

                // while the folder is read-only, a new producer's writer cannot recover the window: it fails too
                byte[] d = small("d");
                assertThrows(RuntimeException.class, () -> publish(store, FAILING, "d", d));
                publish(store, OTHER, "x2", small("x2"));
            } finally {
                assertTrue(topicFolder.toFile().setWritable(true));
            }

            // as a run does: its producers first, then what the topic holds
            ContentStreamProducer next = store.contentStream().producer(FAILING);
            assertNotSame(failing, next);
            assertEquals("c", store.lastPosition(FAILING), "the window the failed writer left, uploaded");
            publish(store, FAILING, "d", small("d"));
            publish(store, OTHER, "x3", small("x3"));
            assertSame(other, store.contentStream().producer(OTHER), "the other topic kept its producer");

            assertEquals(List.of("a", "b", "c", "d"), positions(store, FAILING, "d"));
            assertEquals(List.of("x1", "x2", "x3"), positions(store, OTHER, "x3"));
            try (Stream<Path> left = Files.list(topicFolder)) {
                assertEquals(List.of(), left.filter(file -> file.toString().endsWith(".avro")).toList(),
                        "nothing is left on disk");
            }
        }
    }

    // a store closed while its producer's writer fails throws that failure, and is closed all the same: its client and
    // the topic's folder lock are let go, so a store opened on the same folders once the disk works takes the topic.
    // What the failed close could not write (here no window could be made) is not in the topic, and the run that
    // follows publishes it again from the topic's last position
    @Test
    void thatAStoreClosedOnAFailedWriterLetsTheTopicGo() throws Exception {
        Path temp = Files.createDirectories(folder.resolve("temp"));
        Path topicFolder = temp.resolve(FAILING);
        ContentStore store = store(temp);
        publish(store, FAILING, "a", large(1));
        awaitUploaded(store, temp, "a");
        ContentStreamProducer producer = store.contentStream().producer(FAILING);
        producer.produce(producer.builder().position("b").put("entry", large(2))); // buffered, not yet published
        assertTrue(topicFolder.toFile().setWritable(false));
        try {
            assumeFalse(Files.isWritable(topicFolder), "this user writes to read-only folders");
            // closing publishes what is buffered: b fills the window, which cannot be sealed
            assertThrows(RuntimeException.class, store::close);
            assertTrue(store.isClosed(), "the store is closed although its writer failed");
        } finally {
            assertTrue(topicFolder.toFile().setWritable(true));
        }

        try (ContentStore again = store(temp)) {
            again.contentStream().producer(FAILING);
            assertEquals("a", again.lastPosition(FAILING), "b was never written");
            publish(again, FAILING, "b", large(2));
            assertEquals(List.of("a", "b"), positions(again, FAILING, "b"));
        }
    }

    static ContentStore store(Path temp) throws IOException {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("rawdata.client.provider", "filesystem");
        configuration.put("filesystem.storage-folder", Files.createDirectories(temp.resolveSibling("store")).toString());
        configuration.put("local-temp-folder", temp.toString());
        configuration.put("avro-file.max.seconds", "3600");
        configuration.put("avro-file.max.bytes", String.valueOf(WINDOW_BYTES));
        configuration.put("avro-file.sync.interval", "200");
        configuration.put("listing.min-interval-seconds", "0");
        return ContentStoreInitializer.open("rawdata", configuration);
    }

    static void publish(ContentStore store, String topic, String position, byte[] content) {
        store.bufferDocument(topic, position, "entry", content, null);
        store.publish(topic, position);
    }

    // more than a window holds, and not compressed below it
    static byte[] large(long seed) {
        byte[] content = new byte[WINDOW_BYTES + 1000];
        new Random(seed).nextBytes(content);
        return content;
    }

    static byte[] small(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    // the message is in the topic, and its window gone from the disk
    static void awaitUploaded(ContentStore store, Path temp, String position) throws Exception {
        long end = System.nanoTime() + 10_000_000_000L;
        while (System.nanoTime() < end) {
            var last = store.contentStream().lastMessage(FAILING);
            if (last != null && position.equals(last.position()) && windows(temp.resolve(FAILING)).isEmpty()) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("The window of " + position + " was not uploaded within 10 seconds: "
                + windows(temp.resolve(FAILING)));
    }

    static List<Path> windows(Path topicFolder) throws IOException {
        try (Stream<Path> files = Files.list(topicFolder)) {
            return files.filter(file -> file.toString().endsWith(".avro")).toList();
        }
    }

    static List<String> positions(ContentStore store, String topic, String last) throws InterruptedException {
        List<String> positions = new ArrayList<>();
        store.read(topic, last, (position, content) -> positions.add(position));
        return positions;
    }
}
