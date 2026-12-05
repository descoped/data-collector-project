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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden run of html-list-spec.dc, the example of the query language css, unedited, against a recorded, made-up HTML
 * list of books (recorded/html-list: three pages of three, three and two books, each page with a link to the next
 * but the last). A CSS query splits each page into its books, reads each book's id from an attribute, its title as
 * text and its year through a regular expression, and the next page from the href of the next link; the run ends on
 * the page without one. Each book is stored as its element's HTML, and each page is kept.
 *
 * Each run takes the example's text (SpecificationSource), read into the model.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class HtmlListGoldenRunTest {

    static final String RECORDING = "html-list";
    static final Path GOLDEN = Path.of("src/test/resources/golden/html-list");

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://books.example.test", RECORDING));
    }

    // one run on a given store, which stays open; null for no iteration limit
    void run(ContentStore contentStore, Integer stopAtNumberOfIterations) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.example("html-list"))
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        if (stopAtNumberOfIterations != null) {
            builder.stopAtNumberOfIterations(stopAtNumberOfIterations);
        }
        CompiledRun.run(builder.build());
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    static void assertNoMiss() {
        List<String> misses = RecordedSource.requests(RECORDING).stream().filter(line -> line.startsWith("MISS ")).toList();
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
    // The second run starts at the last page kept, whose books are published already, and follows its next link
    @Test
    void htmlListStopAndContinue() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(contentStore, 4);
            run(contentStore, null);
            assertNoMiss();
            assertEquals(List.of("GET /books?page=1", "GET /books?page=2",
                    "GET /books?page=1", "GET /books?page=2", "GET /books?page=3"), RecordedSource.requests(RECORDING));
            assertGolden(contentStore);
        }
    }
}
