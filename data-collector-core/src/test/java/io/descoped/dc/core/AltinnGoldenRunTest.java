package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.security.TestCertificates;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.AltinnSimulator;
import io.descoped.dc.test.simulator.MaskinportenSimulator;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden run, fourth set (plan row 0.7): the Altinn 3 example specification, unedited, against the simulated Altinn
 * platform (AltinnSimulator, built from the public documentation of Altinn Authentication and Storage: 12 made-up
 * instances, one attachment gone and one failing, which the specification accepts) and the simulated Maskinporten.
 * The certificate bundle the specification names is made by TestCertificates.
 *
 * Each run is made from two sources (SpecificationSource): the JSON example, and the example's text in
 * data-collector-dsl, read into the model and lowered to the engine's nodes. Both give the same golden files.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class AltinnGoldenRunTest {

    static final String STORAGE = "/storage/api/v1/instances";

    static TestCertificates.Material material;

    @Inject
    TestServer testServer;

    @TempDir
    Path scanDir;

    @BeforeAll
    static void generate() throws Exception {
        material = TestCertificates.generate("dc-altinn-test");
    }

    @BeforeEach
    void bundles() throws IOException {
        TestCertificates.pemBundle(scanDir, "ssb-test-certs", material);
        Simulator.maskinporten().reset();
        Simulator.altinn().reset();
    }

    Map<String, String> configuration() {
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", Simulator.hostMapping(testServer, "https://ver2.maskinporten.no", MaskinportenSimulator.NAME)
                        + ";" + Simulator.hostMapping(testServer, "https://platform.tt02.altinn.no", AltinnSimulator.NAME),
                // the ENV values the specification reads
                "spec.ssb.altinn.appId", "ssb/simulert-skjema",
                "spec.maskinporten.clientId", "00000000-0000-0000-0000-0000000a1717",
                "spec.maskinporten.jwtGrant.expiration", "30");
    }

    // the token grant, the exchange, the one page of instances, and each instance's data elements: a form each, and
    // an attachment for every third, of which one is gone (404) and one fails (500)
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void altinn3Test(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration())) {
            Worker.newBuilder()
                    .specification(source.example("altinn3-test"))
                    .configuration(configuration())
                    .buildCertificateFactory(scanDir)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();
            assertEquals(1, Simulator.maskinporten().grants().size());
            List<String> requests = Simulator.altinn().requests();
            assertEquals("GET /authentication/api/v1/exchange/maskinporten", requests.getFirst());
            assertEquals("GET " + STORAGE + "?org=ssb&appId=ssb/simulert-skjema", requests.get(1));
            assertEquals(2 + 12 + 4, requests.size(), requests.toString());
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "altinn-test"),
                    Path.of("src/test/resources/golden/altinn3-test/stream.txt"));
        }
    }
}
