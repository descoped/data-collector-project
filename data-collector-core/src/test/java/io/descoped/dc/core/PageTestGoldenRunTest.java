package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden run of page-test.dc (plan row 0.7), the specification the server's tests run against the event feed
 * (data-collector-server/src/test/resources), unedited, against the event feed of dc's tests (EventFeed, /api/events:
 * pages of 10, the last one starting below 25, then an empty page).
 *
 * Each run takes the example's text (SpecificationSource), read into the model.
 *
 * The default of the specification's parameter base, the URL of its source, is a placeholder (http://0.0.0.0:PORT)
 * that its user fills in, as the server's own test does. Here the value given for base, as a task gives it, is a
 * fixed origin, and the host mapping sends that origin to the feed's host, so the manifests do not name the host's port.
 *
 * Only the entry stream has a golden file. A page's content holds the feed's "next" link, which names the feed's
 * host and port, so the page stream is checked by its positions.
 *
 * Run with -Dgolden.update=true to rewrite the golden file after a deliberate change, and read its diff.
 */
class PageTestGoldenRunTest {

    static final String ORIGIN = "http://page-test.example";

    final SourceHost feed = EventFeed.serve();

    @AfterEach
    void stopTheFeed() {
        feed.close();
    }

    Map<String, String> configuration() {
        return Map.of(
                "data.collector.content.store", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.host-mapping", ORIGIN + "=" + EventFeed.root(feed));
    }

    // one run on a given store, which stays open
    void run(ContentStore contentStore) {
        CompiledRun.run(ExampleSettings.apply(Worker.newBuilder(), "page-test", null)
                .specification(SpecificationSource.pageTest())
                .parameter("base", ORIGIN)
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .build());
    }

    static List<String> positions(ContentStore contentStore, String topic) throws InterruptedException {
        return StreamSnapshot.read(contentStore, topic).lines()
                .filter(line -> line.startsWith("position "))
                .map(line -> line.substring("position ".length()))
                .toList();
    }

    // pages from 1, 11 and 21 are stored, under the marks of the feed (the start is the number 1, a next is the text
    // the source gives); the empty page from 31 ends the run and is not. 30 entries, each with its
    // event document. An entry's manifest holds its page's content-length, which counts the port's digits in the
    // "next" link: a port the system chooses has five
    @Test
    @Timeout(120)
    void pageTest() throws Exception {
        try (ContentStore contentStore = ContentStoreProvider.open("rawdata", configuration())) {
            run(contentStore);
            assertEquals(List.of("1", "\"11\"", "\"21\""), PageRecords.pages(contentStore, "topic").stream()
                    .map(mark -> mark.get("page").toString()).toList());
            assertEquals(30, positions(contentStore, "topic").size());
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "topic"), Path.of("src/test/resources/golden/page-test/stream.txt"));
        }
    }
}
