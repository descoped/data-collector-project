package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.MoveItSimulator;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.BeforeEach;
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
 * Golden runs, fifth set (plan row 0.7): the MOVEit example specification, unedited, against the simulated MOVEit
 * Transfer (MoveItSimulator, built from its public REST API reference: 23 made-up files in the root folder, read 5
 * to a page).
 *
 * Each run is made from two sources (SpecificationSource): the JSON example, and the example's text in
 * data-collector-dsl, read into the model and lowered to the engine's nodes. Both give the same golden files.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class MoveItGoldenRunTest {

    static final String FILES = "/api/v1/folders/100000002/files";

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        Simulator.moveIt().reset();
    }

    Map<String, String> configuration() {
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", Simulator.hostMapping(testServer, "https://moveitapitest.ssb.no", MoveItSimulator.NAME),
                // the ENV values the specification reads
                "spec.moveIt.server.username", MoveItSimulator.USERNAME,
                "spec.moveIt.server.password", MoveItSimulator.PASSWORD);
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    // one run on a given store, which stays open; null for no iteration limit
    void run(SpecificationSource source, ContentStore contentStore, Integer stopAtNumberOfIterations) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(source.example("moveit-test"))
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        if (stopAtNumberOfIterations != null) {
            builder.stopAtNumberOfIterations(stopAtNumberOfIterations);
        }
        builder.build().run();
    }

    static void assertGolden(ContentStore contentStore, String topic, String file) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, topic), Path.of("src/test/resources/golden/moveit-test").resolve(file));
    }

    static List<String> pageRequests() {
        return Simulator.moveIt().requests().stream().filter(request -> request.startsWith("GET " + FILES + "?")).toList();
    }

    static String page(int page) {
        return "GET " + FILES + "?page=" + page + "&perPage=5&sortDirection=asc&sortField=uploadStamp";
    }

    // the grant, the folders, pages 1 to 5 (5, 5, 5, 5 and 3 files) and each file's download
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void moveItTest(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, contentStore, null);
            assertEquals(List.of(page(1), page(2), page(3), page(4), page(5)), pageRequests());
            assertEquals(2 + 5 + 23, Simulator.moveIt().requests().size(), Simulator.moveIt().requests().toString());
            assertGolden(contentStore, "moveit-test", "stream.txt");
            assertGolden(contentStore, "moveit-test-pages", "pages.txt");
        }
    }

    // the first run is cut after page 2's entries, with page 3 asked for ahead; the second starts again from the last
    // page position stored (page 2) and publishes no page or entry twice, so both streams are those of one whole run
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void moveItTestStopAndContinue(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, contentStore, 14);
            List<String> first = pageRequests();
            run(source, contentStore, null);
            List<String> all = pageRequests();
            assertEquals(List.of(page(1), page(2), page(3)), first);
            assertEquals(List.of(page(2), page(3), page(4), page(5)), all.subList(first.size(), all.size()));
            assertGolden(contentStore, "moveit-test", "stream.txt");
            assertGolden(contentStore, "moveit-test-pages", "pages.txt");
        }
    }
}
