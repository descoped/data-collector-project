package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.security.TestCertificates;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.simulator.SiriusSimulator;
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
 * Golden runs, third set (plan row 0.7): the two Sirius example specifications, unedited, against the simulated
 * Sirius tax return sharing (SiriusSimulator, built from the event lists' OpenAPI 1.0.0 and the archived tax return
 * page: 40 made-up persons, 150 events per stage, some of whose tax returns answer 404 SM-001, 404 SM-002 or 410
 * SM-013, which the specifications accept). The certificate bundle the specifications name is made by
 * TestCertificates; plain HTTP does not use it.
 *
 * Each run is made from two sources (SpecificationSource): the JSON example, and the example's text in
 * data-collector-dsl, read into the model and lowered to the engine's nodes. Both give the same golden files.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class SiriusGoldenRunTest {

    static final String EVENTS = "/api/formueinntekt/skattemelding/fastsatt/hendelser/";

    static TestCertificates.Material material;

    @Inject
    TestServer testServer;

    @TempDir
    Path scanDir;

    @BeforeAll
    static void generate() throws Exception {
        material = TestCertificates.generate("dc-sirius-test");
    }

    @BeforeEach
    void bundles() throws IOException {
        TestCertificates.pemBundle(scanDir, "ske-test-certs", material);
        Simulator.sirius().reset();
    }

    Map<String, String> configuration() {
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", Simulator.hostMapping(testServer, "https://api-at.sits.no", SiriusSimulator.NAME));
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
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, topic), Path.of("src/test/resources/golden").resolve(specification).resolve(file));
    }

    static List<String> eventRequests() {
        return Simulator.sirius().requests().stream().filter(request -> request.contains("/hendelser/")).toList();
    }

    // pages of 100 and 50 events, then the empty list past the end; each event's tax return, of which some answer
    // 404 SM-001, 404 SM-002 or 410 SM-013
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void fastsatt(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-sirius-person-fastsatt", contentStore, null);
            assertEquals(List.of(
                    "GET " + EVENTS + "?fraSekvensnummer=1&antall=100",
                    "GET " + EVENTS + "?fraSekvensnummer=101&antall=100",
                    "GET " + EVENTS + "?fraSekvensnummer=151&antall=100"), eventRequests());
            assertEquals(3 + 150, Simulator.sirius().requests().size());
            assertGolden(contentStore, "sirius-person-fastsatt", "ske-sirius-person-fastsatt", "stream.txt");
        }
    }

    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void utkast(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-sirius-person-utkast", contentStore, null);
            assertEquals(3 + 150, Simulator.sirius().requests().size());
            assertGolden(contentStore, "sirius-person-utkast", "ske-sirius-person-utkast", "stream.txt");
        }
    }

    // the first run is cut inside the first page; the second asks for the event list from the last position + 1
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void fastsattStopAndContinue(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-sirius-person-fastsatt", contentStore, 21);
            List<String> first = eventRequests();
            run(source, "ske-sirius-person-fastsatt", contentStore, null);
            List<String> all = eventRequests();
            assertEquals("GET " + EVENTS + "?fraSekvensnummer=1&antall=100", first.getFirst());
            assertEquals("GET " + EVENTS + "?fraSekvensnummer=22&antall=100", all.get(first.size()));
            assertGolden(contentStore, "sirius-person-fastsatt", "ske-sirius-person-fastsatt", "stream-stop-and-continue.txt");
        }
    }
}
