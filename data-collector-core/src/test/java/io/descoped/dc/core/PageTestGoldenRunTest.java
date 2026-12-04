package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden run of page-test.json (plan row 0.7), the specification the server ships as its example task
 * (data-collector-server, worker.config), unedited, against the mock event feed of the test server (/api/events:
 * pages of 10, the last one starting below 25, then an empty page).
 *
 * Each run is made from two sources (SpecificationSource): the JSON example, and the example's text in
 * data-collector-dsl, read into the model and lowered to the engine's nodes. Both give the same golden files.
 *
 * The specification's baseURL is a placeholder (http://0.0.0.0:PORT) that its user fills in, as the server's own
 * test does. Here a baseURL variable given to the worker, which wins over the specification's, is a fixed origin, and
 * the host mapping sends that origin to the test server, so the manifests do not name the test server's port.
 *
 * Only the entry stream has a golden file. A page's content holds the feed's "next" link, which names the test
 * server's own port, so the page stream is checked by its positions.
 *
 * Run with -Dgolden.update=true to rewrite the golden file after a deliberate change, and read its diff.
 */
@ExtendWith(TestServerExtension.class)
class PageTestGoldenRunTest {

    static final String ORIGIN = "http://page-test.example";

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        String server = testServer.testURL("");
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", ORIGIN + "=" + (server.endsWith("/") ? server.substring(0, server.length() - 1) : server));
    }

    // one run on a given store, which stays open
    void run(SpecificationSource source, ContentStore contentStore) {
        Worker.newBuilder()
                .specification(source.pageTest())
                .variable("baseURL", ORIGIN)
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .build()
                .run();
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
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void pageTest(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration())) {
            run(source, contentStore);
            assertEquals(List.of("1", "11", "21"), positions(contentStore, "topic-pages"));
            assertEquals(30, positions(contentStore, "topic").size());
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "topic"), Path.of("src/test/resources/golden/page-test/stream.txt"));
        }
    }
}
