package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden run of html-list-spec.dc, the example of the query language css, unedited, against a recorded, made-up HTML
 * list of books (recorded/html-list: three pages of three, three and two books, each page with a link to the next
 * but the last). A CSS query splits each page into its books, reads each book's id from an attribute, its title as
 * text and its year through a regular expression, and the next page from the href of the next link; the run ends on
 * the page without one. Each book is stored as its element's HTML, and each page is kept.
 *
 * Each run takes the example's text (SpecificationSource), read into the model. The source allows at most 2 requests
 * at once and 10 a second; the feed asks for one page at a time, so the run is as it would be without them.
 *
 * A second recording, html-list-busy, is the same source busy once: it answers the second page 429 with
 * Retry-After: 1 first, and the page after that. The run waits, asks again, and collects the same stream: the golden
 * files of html-list.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class HtmlListGoldenRunTest {

    static final String RECORDING = "html-list";
    static final String BUSY = "html-list-busy";
    static final Path GOLDEN = Path.of("src/test/resources/golden/html-list");

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        return configuration(RECORDING);
    }

    Map<String, String> configuration(String recording) {
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://books.example.test", recording));
    }

    // one run on a given store, which stays open; null for no iteration limit
    void run(ContentStore contentStore, Integer stopAtNumberOfIterations) {
        run(contentStore, stopAtNumberOfIterations, RECORDING);
    }

    void run(ContentStore contentStore, Integer stopAtNumberOfIterations, String recording) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.example("html-list"))
                .configuration(configuration(recording))
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        ExampleSettings.apply(builder, "html-list", stopAtNumberOfIterations);
        CompiledRun.run(builder.build());
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    static void assertNoMiss() {
        assertNoMiss(RECORDING);
    }

    static void assertNoMiss(String recording) {
        List<String> misses = RecordedSource.requests(recording).stream().filter(line -> line.startsWith("MISS ")).toList();
        assertTrue(misses.isEmpty(), "requests the recording has no answer for: " + misses);
    }

    static void assertGolden(ContentStore contentStore) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "books"), GOLDEN.resolve("stream.txt"));
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "books-pages"), GOLDEN.resolve("pages.txt"));
    }

    @Test
    void htmlList() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(contentStore, null);
            assertNoMiss();
            assertEquals(List.of("GET /books?page=1", "GET /books?page=2", "GET /books?page=3"),
                    RecordedSource.requests(RECORDING));
            assertGolden(contentStore);
        }
    }

    // the limit counts each page and each entry: 4 publishes the first page and cuts the second before its first book.
    // The second run resumes the feed at the next page of the last page kept
    @Test
    void htmlListStopAndContinue() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(contentStore, 4);
            run(contentStore, null);
            assertNoMiss();
            assertEquals(List.of("GET /books?page=1", "GET /books?page=2",
                    "GET /books?page=2", "GET /books?page=3"), RecordedSource.requests(RECORDING));
            assertGolden(contentStore);
        }
    }

    // the source answers the second page 429 with Retry-After: 1 once: the run waits a second, asks again and collects
    // what it collects from the source that is never busy
    @Test
    void htmlListBusyOnce() throws Exception {
        RecordedSource.reset(BUSY);
        try (ContentStore contentStore = store()) {
            long started = System.nanoTime();
            run(contentStore, null, BUSY);
            assertNoMiss(BUSY);
            assertEquals(List.of("GET /books?page=1", "GET /books?page=2", "GET /books?page=2", "GET /books?page=3"),
                    RecordedSource.requests(BUSY));
            assertTrue(System.nanoTime() - started >= TimeUnit.MILLISECONDS.toNanos(900), "waited as Retry-After says");
            assertGolden(contentStore);
        }
    }
}
