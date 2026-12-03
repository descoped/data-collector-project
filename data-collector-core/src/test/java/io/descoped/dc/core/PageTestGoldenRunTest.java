package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden run of page-test.json (plan row 0.7), the specification the server ships as its example task
 * (data-collector-server, worker.config), unedited, against the mock event feed of the test server (/api/events:
 * pages of 10, the last one starting below 25, then an empty page).
 *
 * The specification's baseURL is a placeholder (http://0.0.0.0:PORT) that its user fills in, as the server's own
 * test does. Here it is filled with a fixed origin, and the host mapping sends that origin to the test server, so the
 * manifests do not name the test server's port. (A baseURL variable given to the worker would not do: the
 * specification starts with a Paginate, which lays the specification's variables over the worker's.)
 *
 * Only the entry stream has a golden file. A page's content holds the feed's "next" link, which names the test
 * server's own port, so the page stream is checked by its positions.
 *
 * Run with -Dgolden.update=true to rewrite the golden file after a deliberate change, and read its diff.
 */
@ExtendWith(TestServerExtension.class)
class PageTestGoldenRunTest {

    static final String PLACEHOLDER = "http://0.0.0.0:PORT";
    static final String ORIGIN = "http://page-test.example";
    static final Path SPECIFICATION = BrregGoldenRunTest.REPOSITORY.resolve("data-collector-server/src/main/resources/worker.config/page-test.json");

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        String server = testServer.testURL("");
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", ORIGIN + "=" + (server.endsWith("/") ? server.substring(0, server.length() - 1) : server));
    }

    // one run on a given store, which stays open; null for no iteration limit
    void run(ContentStore contentStore, Integer stopAtNumberOfIterations) throws IOException {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(Specification.deserialize(Files.readString(SPECIFICATION).replace(PLACEHOLDER, ORIGIN)))
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        if (stopAtNumberOfIterations != null) {
            builder.stopAtNumberOfIterations(stopAtNumberOfIterations);
        }
        builder.build().run();
    }

    static List<String> positions(ContentStore contentStore, String topic) throws InterruptedException {
        return StreamSnapshot.read(contentStore, topic).lines()
                .filter(line -> line.startsWith("position "))
                .map(line -> line.substring("position ".length()))
                .toList();
    }

    // pages from 1, 11 and 21 are stored; the empty page from 31 ends the run and is not. 30 entries, each with its
    // event document. An entry's manifest holds its page's content-length, which counts the port's digits in the
    // "next" link: a port the system chooses has five
    @Test
    @Timeout(120)
    void pageTest() throws Exception {
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration())) {
            run(contentStore, null);
            assertEquals(List.of("1", "11", "21"), positions(contentStore, "topic-pages"));
            assertEquals(30, positions(contentStore, "topic").size());
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "topic"), Path.of("src/test/resources/golden/page-test/stream.txt"));
        }
    }
}
