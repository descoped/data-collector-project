package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.security.TestCertificates;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.MaskinportenSimulator;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.simulator.TollSimulator;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden runs, second set (plan row 0.7): the two Toll Tvinn example specifications, unedited, against the simulated
 * Maskinporten token endpoint and the simulated clearance feed (TollSimulator: 45 made-up declarations). Simulated,
 * regression only: Toll does not document the feed, so the golden files show that the engine did not change, not that
 * the specifications match Toll. The certificate bundles they name are made by TestCertificates; plain HTTP on the
 * test server does not use them, so mTLS is not covered here.
 *
 * Each run is made from two sources (SpecificationSource): the JSON example, and the example's text in
 * data-collector-dsl, read into the model and lowered to the engine's nodes. Both give the same golden files.
 *
 * The iteration limit counts pages and entries, so with pages of 10 entries, 11 * k publishes k whole pages and cuts
 * the next one before its first entry. Run with -Dgolden.update=true to rewrite the golden files after a deliberate
 * change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class TollGoldenRunTest {

    static final Path GOLDEN = Path.of("src/test/resources/golden");

    // the id of the simulated feed's 20th entry (index 19)
    static final String TOLL_ID_20 = "urn:uuid:" + java.util.UUID.nameUUIDFromBytes("toll-clearance-19".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    static TestCertificates.Material material;

    @Inject
    TestServer testServer;

    @TempDir
    Path scanDir;

    @BeforeAll
    static void generate() throws Exception {
        material = TestCertificates.generate("dc-toll-test");
    }

    @BeforeEach
    void bundles() throws IOException {
        TestCertificates.pemBundle(scanDir, "ssb-test-certs", material);
        TestCertificates.pemBundle(scanDir, "toll-test-certs", material);
        Simulator.maskinporten().reset();
        Simulator.toll().reset();
    }

    Map<String, String> configuration() {
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", Simulator.hostMapping(testServer, "https://ver2.maskinporten.no", MaskinportenSimulator.NAME)
                        + ";" + Simulator.hostMapping(testServer, "https://api-test.toll.no", TollSimulator.NAME));
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    // one run on a given store, which stays open; null for no iteration limit
    void run(SpecificationSource source, String specification, ContentStore contentStore,
             Integer stopAtNumberOfIterations) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(source.example(specification))
                .configuration(configuration())
                .buildCertificateFactory(scanDir)
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        if (stopAtNumberOfIterations != null) {
            builder.stopAtNumberOfIterations(stopAtNumberOfIterations);
        }
        builder.build().run();
    }

    static void assertGolden(ContentStore contentStore, String topic, String specification, String file) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, topic), GOLDEN.resolve(specification).resolve(file));
    }

    static void assertOnlyFeedRequests() {
        assertTrue(Simulator.toll().requests().stream().allMatch(request -> request.startsWith("GET /api/declaration/declaration-clearance-feed/atom?")),
                Simulator.toll().requests().toString());
    }

    // a token, then pages of 10: five with entries and the empty one that ends the feed
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void tollTvinnTest(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "toll-tvinn-test", contentStore, null);
            assertEquals(1, Simulator.maskinporten().grants().size());
            assertEquals(6, Simulator.toll().requests().size(), Simulator.toll().requests().toString());
            assertOnlyFeedRequests();
            assertGolden(contentStore, "tvinn-test", "toll-tvinn-test", "stream.txt");
            assertGolden(contentStore, "tvinn-test-pages", "toll-tvinn-test", "pages.txt");
        }
    }

    // resumes from the last position, the id of the newest entry published, which is the marker of the next page
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void tollTvinnTestStopAndContinue(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "toll-tvinn-test", contentStore, 11 * 2);
            int firstRun = Simulator.toll().requests().size();
            run(source, "toll-tvinn-test", contentStore, null);
            assertEquals(2, Simulator.maskinporten().grants().size(), "one grant for each run");
            assertEquals(3, firstRun, "two pages and the third, cut before its first entry");
            // the second run starts after the newest entry of page 2 (the 20th), the marker of page 3
            assertEquals("GET /api/declaration/declaration-clearance-feed/atom?marker=" + TOLL_ID_20 + "&limit=10&direction=forward",
                    Simulator.toll().requests().get(firstRun));
            assertEquals(firstRun + 4, Simulator.toll().requests().size(), "pages 3, 4 and 5, and the empty page");
            assertOnlyFeedRequests();
            assertGolden(contentStore, "tvinn-test", "toll-tvinn-test", "stream.txt");
            assertGolden(contentStore, "tvinn-test-pages", "toll-tvinn-test", "pages.txt");
        }
    }

    // the client certificate is the credential; no token. Pages of 25: two with entries and the empty one
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void tollTvinnApiTest(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "toll-tvinn-api-test", contentStore, null);
            assertEquals(0, Simulator.maskinporten().grants().size());
            assertEquals(3, Simulator.toll().requests().size(), Simulator.toll().requests().toString());
            assertOnlyFeedRequests();
            assertGolden(contentStore, "tvinn-test", "toll-tvinn-api-test", "stream.txt");
            assertGolden(contentStore, "tvinn-test-pages", "toll-tvinn-api-test", "pages.txt");
        }
    }
}
