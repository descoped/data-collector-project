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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs, fifth set (plan row 0.7): the MOVEit example specification, unedited, against the simulated MOVEit
 * Transfer (MoveItSimulator, built from its public REST API reference: 23 made-up files in the root folder, read 5
 * to a page).
 *
 * Each run takes the example's text (SpecificationSource), read into the model.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class MoveItGoldenRunTest {

    static final String FILES = "/api/v1/folders/100000002/files";

    @Inject
    TestServer testServer;

    @TempDir
    Path secretsDir;

    @BeforeEach
    void reset() {
        Simulator.moveIt().reset();
    }

    Map<String, String> configuration() {
        Path secrets = secretsDir.resolve("moveit.secrets");
        try {
            Files.writeString(secrets, "moveIt.server.password=" + MoveItSimulator.PASSWORD + "\n",
                    StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", Simulator.hostMapping(testServer, "https://moveitapitest.ssb.no", MoveItSimulator.NAME),
                // the setting the specification reads, the secrets provider that holds its password, and the origin
                // the password may go to
                "spec.moveIt.server.username", MoveItSimulator.USERNAME,
                "data.collector.secrets.provider", "safe-configuration",
                "data.collector.secrets.property-resource-path", secrets.toString(),
                "data.collector.credentials.moveIt.server.password.origins", "https://moveitapitest.ssb.no");
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    // one run on a given store, which stays open; null for no iteration limit
    void run(ContentStore contentStore, Integer stopAtNumberOfIterations) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.example("moveit-test"))
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        ExampleSettings.apply(builder, "moveit-test", stopAtNumberOfIterations);
        CompiledRun.run(builder.build());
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
    @Test
    @Timeout(120)
    void moveItTest() throws Exception {
        try (ContentStore contentStore = store()) {
            run(contentStore, null);
            assertEquals(List.of(page(1), page(2), page(3), page(4), page(5)), pageRequests());
            assertEquals(2 + 5 + 23, Simulator.moveIt().requests().size(), Simulator.moveIt().requests().toString());
            assertGolden(contentStore, "moveit-test", "stream.txt");
            assertGolden(contentStore, "moveit-test-pages", "pages.txt");
        }
    }

    // the first run is cut after page 2's entries, with page 3 asked for ahead; the second resumes the feed at the next
    // page of the last page kept (page 3) and publishes no page or entry twice, so both streams are those of one whole
    // run
    @Test
    @Timeout(120)
    void moveItTestStopAndContinue() throws Exception {
        try (ContentStore contentStore = store()) {
            run(contentStore, 14);
            List<String> first = pageRequests();
            run(contentStore, null);
            List<String> all = pageRequests();
            assertEquals(List.of(page(1), page(2), page(3)), first);
            assertEquals(List.of(page(3), page(4), page(5)), all.subList(first.size(), all.size()));
            assertGolden(contentStore, "moveit-test", "stream.txt");
            assertGolden(contentStore, "moveit-test-pages", "pages.txt");
        }
    }
}
