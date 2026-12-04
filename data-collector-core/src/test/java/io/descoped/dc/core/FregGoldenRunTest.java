package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.security.TestCertificates;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.FregSimulator;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs, second set (plan row 0.7): the five FREG example specifications, unedited, against the simulated
 * Folkeregisteret (FregSimulator, built from Skatteetaten's public documentation: 10 made-up persons, 25 events) and
 * the simulated Maskinporten. The Svalbard register (BRSV) is not publicly documented, so its runs are regression only.
 * The certificate bundles the specifications name are made by TestCertificates; plain HTTP does not use them.
 *
 * Each run is made from two sources (SpecificationSource): the JSON example, and the example's text in
 * data-collector-dsl, read into the model and lowered to the engine's nodes. Both give the same golden files.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class FregGoldenRunTest {

    static final Path GOLDEN = Path.of("src/test/resources/golden");
    static final String OMH = "/folkeregisteret/offentlig-med-hjemmel/api/v1";
    static final String BRSV = "/folkeregisteret/api/brsv/v1";
    static final List<String> ORIGINS = List.of(
            "https://folkeregisteret-api-konsument.sits.no",
            "https://folkeregisteret-api-konsument-playground.sits.no",
            "https://folkeregisteret.api.skatteetaten.no");

    static TestCertificates.Material material;

    @Inject
    TestServer testServer;

    @TempDir
    Path scanDir;

    @BeforeAll
    static void generate() throws Exception {
        material = TestCertificates.generate("dc-freg-test");
    }

    @BeforeEach
    void bundles() throws IOException {
        for (String bundle : List.of("ske-test-certs", "ske-p12-certs", "ssb-test-certs")) {
            TestCertificates.pemBundle(scanDir, bundle, material);
        }
        Simulator.maskinporten().reset();
        Simulator.freg().reset();
    }

    Map<String, String> configuration() {
        StringBuilder mapping = new StringBuilder();
        mapping.append(Simulator.hostMapping(testServer, "https://ver2.maskinporten.no", MaskinportenSimulator.NAME));
        mapping.append(';').append(Simulator.hostMapping(testServer, "https://maskinporten.no", MaskinportenSimulator.NAME));
        for (String origin : ORIGINS) {
            mapping.append(';').append(Simulator.hostMapping(testServer, origin, FregSimulator.NAME));
        }
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.hostMapping", mapping.toString());
        // the ENV values the Maskinporten specifications read
        configuration.put("spec.ssb.ske.freg.clientId", "00000000-0000-0000-0000-00000000f4e9");
        configuration.put("spec.ssb.ske.freg.prod.clientId", "00000000-0000-0000-0000-00000000f4e9");
        configuration.put("spec.ssb.jwtGrant.expiration", "30");
        return configuration;
    }

    ContentStore store() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration());
    }

    // one run on a given store, which stays open; null for no iteration limit
    void run(SpecificationSource source, String specification, ContentStore contentStore, Integer stopAtNumberOfIterations,
             Map<String, String> variables) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(source.example(specification))
                .configuration(configuration())
                .buildCertificateFactory(scanDir)
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        variables.forEach(builder::variable);
        if (stopAtNumberOfIterations != null) {
            builder.stopAtNumberOfIterations(stopAtNumberOfIterations);
        }
        builder.build().run();
    }

    static void assertGolden(ContentStore contentStore, String topic, String specification, String file) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, topic), GOLDEN.resolve(specification).resolve(file));
    }

    // the feed's one page of 25 events and the page past the end; each event's document and person
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void konsumentTest(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-freg-konsument-test", contentStore, null, Map.of());
            assertEquals(2 + 25 + 25, Simulator.freg().requests().size(), Simulator.freg().requests().toString());
            assertGolden(contentStore, "freg-konsument-test", "ske-freg-konsument-test", "stream.txt");
            assertGolden(contentStore, "freg-konsument-test-pages", "ske-freg-konsument-test", "pages.txt");
        }
    }

    // the first run is cut inside the feed's only page, after 11 entries; the second asks for the feed from the last
    // position + 1. Positions and contents are those of one run; the manifests of the entries after the cut name the
    // second page, so the stream has golden files of its own
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void konsumentTestStopAndContinue(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-freg-konsument-test", contentStore, 11, Map.of());
            int firstRun = Simulator.freg().requests().size();
            run(source, "ske-freg-konsument-test", contentStore, null, Map.of());
            assertEquals("GET " + OMH + "/hendelser/feed/?seq=12", Simulator.freg().requests().get(firstRun));
            assertGolden(contentStore, "freg-konsument-test", "ske-freg-konsument-test", "stream-stop-and-continue.txt");
            assertGolden(contentStore, "freg-konsument-test-pages", "ske-freg-konsument-test", "pages-stop-and-continue.txt");
        }
    }

    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void playground(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-freg-playground", contentStore, null, Map.of());
            assertEquals(2 + 25 + 25, Simulator.freg().requests().size(), Simulator.freg().requests().toString());
            assertGolden(contentStore, "freg-playground", "ske-freg-playground", "stream.txt");
            assertGolden(contentStore, "freg-playground-pages", "ske-freg-playground", "pages.txt");
        }
    }

    // the Svalbard register with a Maskinporten token; each person with its history
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void brsvKonsumentTest(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-freg-brsv-konsument-test", contentStore, null, Map.of());
            assertEquals(1, Simulator.maskinporten().grants().size());
            assertGolden(contentStore, "freg-brsv-konsument-test", "ske-freg-brsv-konsument-test", "stream.txt");
            assertGolden(contentStore, "freg-brsv-konsument-test-pages", "ske-freg-brsv-konsument-test", "pages.txt");
        }
    }

    // the requests to the register, with job ids and document ids as <job> and <doc>, and the parts left out
    static List<String> fregRequests() {
        return Simulator.freg().requests().stream()
                .map(request -> request.replaceAll("uttrekk/[0-9a-f-]{36}/", "uttrekk/<job>/")
                        .replaceAll("arkiv/[0-9a-f]{32}\\?.*", "arkiv/<doc>"))
                .toList();
    }

    // The requests of a complete extract: the job, then each batch of up to 4 documents with the lookups of its
    // documents, then the empty batch that ends it.
    static List<String> extractRequests(String api, int feedSequence, int documents) {
        List<String> requests = new ArrayList<>();
        requests.add("GET " + api + "/uttrekk/komplett?feedsekvensnr=" + feedSequence);
        int batches = (documents + 3) / 4;
        for (int batch = 0; batch <= batches; batch++) {
            requests.add("GET " + api + "/uttrekk/<job>/batch/" + batch);
            for (int document = 0; batch < batches && document < Math.min(4, documents - 4 * batch); document++) {
                requests.add("GET " + api + "/personer/arkiv/<doc>");
            }
        }
        return requests.stream().sorted().toList();
    }

    static List<String> sortedFregRequests() {
        return fregRequests().stream().sorted().toList();
    }

    // as written, the example asks for the extract from sequence number 0: every person document valid then (none)
    // and every later change, so all 25 documents in batches of 4, then {} ends the run (the paginate's next batch is
    // never null; the batch with no documents ends it). The order of the requests varies, as the next batch is asked
    // for while the documents of the last are still fetched
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void bulkUttrekk(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-freg-bulk-uttrekk", contentStore, null, Map.of());
            assertEquals(extractRequests(OMH, 0, 25), sortedFregRequests());
            assertGolden(contentStore, "freg-uttrekk-komplett", "ske-freg-bulk-uttrekk", "stream.txt");
        }
    }

    // a variable given to the worker wins over the specification's context variable of the same name; from the last
    // event, the extract is the 10 persons' documents valid then, and no later change
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void bulkUttrekkFromTheLastEvent(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-freg-bulk-uttrekk", contentStore, null, Map.of("fromFeedSequence", "25"));
            assertEquals(extractRequests(OMH, 25, 10), sortedFregRequests());
            assertGolden(contentStore, "freg-uttrekk-komplett", "ske-freg-bulk-uttrekk", "stream-feedsekvensnr-25.txt");
        }
    }

    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void brsvBulkUttrekk(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-freg-brsv-bulk-uttrekk", contentStore, null, Map.of());
            assertEquals(1, Simulator.maskinporten().grants().size());
            assertEquals(extractRequests(BRSV, 0, 25), sortedFregRequests());
            assertGolden(contentStore, "freg-brsv-uttrekk-komplett", "ske-freg-brsv-bulk-uttrekk", "stream.txt");
        }
    }

    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    @Timeout(120)
    void brsvBulkUttrekkFromTheLastEvent(SpecificationSource source) throws Exception {
        try (ContentStore contentStore = store()) {
            run(source, "ske-freg-brsv-bulk-uttrekk", contentStore, null, Map.of("fromFeedSequence", "25"));
            assertEquals(1, Simulator.maskinporten().grants().size());
            assertEquals(extractRequests(BRSV, 25, 10), sortedFregRequests());
            assertGolden(contentStore, "freg-brsv-uttrekk-komplett", "ske-freg-brsv-bulk-uttrekk", "stream-feedsekvensnr-25.txt");
        }
    }
}
