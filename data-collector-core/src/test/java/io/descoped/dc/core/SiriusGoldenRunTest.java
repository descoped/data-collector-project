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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs, third set (plan row 0.7): the Sirius example specification, unedited, run for each of its two events
 * (its parameter event: utkast, its default, and fastsatt, given as a task gives it), against the simulated
 * Sirius tax return sharing (SiriusSimulator, built from the event lists' OpenAPI 1.0.0 and the archived tax return
 * page: 40 made-up persons, 150 events per stage, some of whose tax returns answer 404 SM-001, 404 SM-002 or 410
 * SM-013, which the specifications accept). The certificate bundle the specifications name is made by
 * TestCertificates; plain HTTP does not use it.
 *
 * Each run takes the example's text (SpecificationSource), read into the model.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class SiriusGoldenRunTest {

    static final String SIRIUS = "ske-sirius-person";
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

    // one run of the example for an event on a given store, which stays open; null for the default event and for no
    // iteration limit
    void run(String event, ContentStore contentStore, Integer stopAtNumberOfIterations) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.example(SIRIUS))
                .configuration(configuration())
                .buildCertificateFactory(scanDir)
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        if (event != null) {
            builder.parameter("event", event);
        }
        ExampleSettings.apply(builder, SIRIUS, stopAtNumberOfIterations);
        CompiledRun.run(builder.build());
    }

    static void assertGolden(ContentStore contentStore, String topic, String specification, String file) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, topic), Path.of("src/test/resources/golden").resolve(specification).resolve(file));
    }

    static List<String> eventRequests() {
        return Simulator.sirius().requests().stream().filter(request -> request.contains("/hendelser/")).toList();
    }

    // pages of 100 and 50 events, then the empty list past the end; each event's tax return, of which some answer
    // 404 SM-001, 404 SM-002 or 410 SM-013
    @Test
    @Timeout(120)
    void fastsatt() throws Exception {
        try (ContentStore contentStore = store()) {
            run("fastsatt", contentStore, null);
            assertEquals(List.of(
                    "GET " + EVENTS + "?fraSekvensnummer=1&antall=100",
                    "GET " + EVENTS + "?fraSekvensnummer=101&antall=100",
                    "GET " + EVENTS + "?fraSekvensnummer=151&antall=100"), eventRequests());
            assertEquals(3 + 150, Simulator.sirius().requests().size());
            assertGolden(contentStore, "sirius-person-fastsatt", "ske-sirius-person-fastsatt", "stream.txt");
        }
    }

    @Test
    @Timeout(120)
    void utkast() throws Exception {
        try (ContentStore contentStore = store()) {
            run(null, contentStore, null);
            assertEquals(3 + 150, Simulator.sirius().requests().size());
            assertGolden(contentStore, "sirius-person-utkast", "ske-sirius-person-utkast", "stream.txt");
        }
    }

    // the first run is cut inside the first page, so no page of the feed is complete: the second starts the feed again
    // from its start, finds the entries written, and writes the rest: the stream of one whole run, its golden file
    @Test
    @Timeout(120)
    void fastsattStopAndContinue() throws Exception {
        try (ContentStore contentStore = store()) {
            run("fastsatt", contentStore, 21);
            List<String> first = eventRequests();
            run("fastsatt", contentStore, null);
            List<String> all = eventRequests();
            assertEquals("GET " + EVENTS + "?fraSekvensnummer=1&antall=100", first.getFirst());
            assertEquals("GET " + EVENTS + "?fraSekvensnummer=1&antall=100", all.get(first.size()));
            assertGolden(contentStore, "sirius-person-fastsatt", "ske-sirius-person-fastsatt", "stream.txt");
        }
    }
}
