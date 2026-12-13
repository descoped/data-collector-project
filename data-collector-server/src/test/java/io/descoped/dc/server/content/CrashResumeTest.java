package io.descoped.dc.server.content;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.server.SpecificationTexts;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * A run on the filesystem provider whose process crashes after its publishes returned: nothing is uploaded yet (the
 * upload window is an hour), and the next process starts from a copy of the buffer folder, as after a restart. The
 * resumed run must write every entry and page once (rawdata-client 3.2: a returned publish survives the crash, and a
 * topic's last message holds it once a producer of the topic exists, which the worker opens before it reads what is
 * committed). The specification is text, read into its model as the server reads the body of PUT /tasks.
 */
class CrashResumeTest {

    final SourceHost feed = EventFeed.serve();

    @AfterEach
    void stopTheFeed() {
        feed.close();
    }

    Specification specification(int stopAt) {
        return specification(feed, stopAt);
    }

    // the event feed to stopAt, in pages of 10 from position 1, or from the page mark a run before kept, the
    // pages kept and each entry stored (the run reads ahead 15)
    static Specification specification(SourceHost feed, int stopAt) {
        return SpecificationTexts.read("""
                specification crash "pages" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "crash"
                  source "%s" {
                    header accept = "application/xml"
                  }

                  feed loop "%s?position=${fromPosition}&pageSize=10&stopAt=%d" {
                    start fromPosition = 1
                    items xpath '/feed/entry' key xpath '/entry/id' {
                      store entry
                    }
                    next fromPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
                  }
                }
                """.formatted(EventFeed.root(feed), EventFeed.url(feed, "/api/events"), stopAt));
    }

    static Map<String, String> configuration(Path store, Path temp) {
        return Map.of(
                "data.collector.content.store", "rawdata",
                "rawdata.client.provider", "filesystem",
                "filesystem.storage-folder", store.toString(),
                "local-temp-folder", temp.toString(),
                "avro-file.max.seconds", "3600",
                "avro-file.max.bytes", "67108864",
                "avro-file.sync.interval", "200",
                "listing.min-interval-seconds", "0");
    }

    static void run(ContentStore contentStore, Map<String, String> configuration, Specification specification) {
        Worker.newBuilder()
                .specification(specification)
                .configuration(configuration)
                .contentStore(contentStore)
                .readAhead(15)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .build()
                .run();
    }

    @Test
    void thatARunResumedAfterACrashWritesEveryPositionOnce() throws Exception {
        Path root = Path.of("target", "crash-resume-test", UUID.randomUUID().toString()).toAbsolutePath();
        Path store = Files.createDirectories(root.resolve("store"));
        Path temp = Files.createDirectories(root.resolve("temp"));
        Path tempAfterCrash = root.resolve("temp-after-crash");

        // the first process: its publishes return, then it crashes before anything is uploaded. The store is left open
        // on purpose: closing it would upload its windows, which a crash does not. Its folders stay under target/
        Map<String, String> before = configuration(store, temp);
        ContentStore crashed = ContentStoreProvider.open("rawdata", before);
        run(crashed, before, specification(30));
        copy(temp, tempAfterCrash);

        // the next process, on what the crash left; the feed has grown meanwhile. Its worker opens the topics' producers
        // before it reads what is committed (Worker.openTopics): without that, the crashed run's entries are written twice
        Map<String, String> after = configuration(store, tempAfterCrash);
        try (ContentStore resumed = ContentStoreProvider.open("rawdata", after)) {
            run(resumed, after, specification(50));
        }

        Map<String, String> reading = configuration(store, Files.createDirectories(root.resolve("temp-reader")));
        try (ContentStore reader = ContentStoreProvider.open("rawdata", reading)) {
            assertEquals(LongStream.rangeClosed(1, 50).boxed().toList(), positions(reader, "crash"), "every entry once, in order");
            assertEquals(PAGES, pages(reader, "crash"), "every page once, in order");
        }
    }

    // a list of the event feed's first entries, count of them, each entry stored: its records are a pass and an end
    static Specification list(SourceHost feed, int count) {
        return SpecificationTexts.read("""
                specification crash "a list" {
                  uses api 1, xpath 1
                  topic "crash"
                  source "%s" {
                    header accept = "application/xml"
                  }

                  get list "%s?position=1&pageSize=%d&stopAt=-1" {
                    items xpath '/feed/entry' key xpath '/entry/id' {
                      store entry
                    }
                  }
                }
                """.formatted(EventFeed.root(feed), EventFeed.url(feed, "/api/events"), count));
    }

    // a list's records are as durable as a feed's: the next process reads the list's end, though the crash left it in
    // the page topic's window, lists again and writes only what the list gained
    @Test
    void thatAListResumedAfterACrashWritesEveryPositionOnce() throws Exception {
        Path root = Path.of("target", "crash-resume-test", UUID.randomUUID().toString()).toAbsolutePath();
        Path store = Files.createDirectories(root.resolve("store"));
        Path temp = Files.createDirectories(root.resolve("temp"));
        Path tempAfterCrash = root.resolve("temp-after-crash");

        Map<String, String> before = configuration(store, temp);
        ContentStore crashed = ContentStoreProvider.open("rawdata", before);
        run(crashed, before, list(feed, 30));
        copy(temp, tempAfterCrash);

        Map<String, String> after = configuration(store, tempAfterCrash);
        try (ContentStore resumed = ContentStoreProvider.open("rawdata", after)) {
            run(resumed, after, list(feed, 50));
        }

        Map<String, String> reading = configuration(store, Files.createDirectories(root.resolve("temp-reader")));
        try (ContentStore reader = ContentStoreProvider.open("rawdata", reading)) {
            assertEquals(LongStream.rangeClosed(1, 50).boxed().toList(), positions(reader, "crash"), "every entry once, in order");
        }
    }

    static void copy(Path from, Path to) throws IOException {
        try (Stream<Path> paths = Files.walk(from)) {
            for (Path path : paths.toList()) {
                Path target = to.resolve(from.relativize(path).toString());
                if (Files.isDirectory(path)) {
                    Files.createDirectories(target);
                } else {
                    Files.copy(path, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    // the pages of the feed to 50, by their paging value
    static final List<String> PAGES = List.of("1", "11", "21", "31", "41");

    // the paging value of each page kept on the topic's pages, in order: the field page of each page record's mark
    static List<String> pages(ContentStore contentStore, String topic) throws InterruptedException, IOException {
        List<String> pages = new ArrayList<>();
        ContentStreamConsumer consumer = contentStore.contentStream().consumer(topic + "-pages");
        ContentStreamBuffer buffer;
        while ((buffer = consumer.receive(2, TimeUnit.SECONDS)) != null) {
            if (new ObjectMapper().readTree(buffer.position()).path("kind").asText().equals("page")) {
                pages.add(new ObjectMapper().readTree(buffer.get("mark")).get("page").asText());
            }
        }
        return pages;
    }

    static List<Long> positions(ContentStore contentStore, String topic) throws InterruptedException {
        List<Long> positions = new ArrayList<>();
        ContentStreamConsumer consumer = contentStore.contentStream().consumer(topic);
        ContentStreamBuffer buffer;
        while ((buffer = consumer.receive(2, TimeUnit.SECONDS)) != null) {
            positions.add(Long.parseLong(buffer.position()));
        }
        return positions;
    }
}
