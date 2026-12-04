package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import javax.inject.Inject;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden runs, first set (plan row 0.4): the three Enhetsregisteret example specifications, unedited, run offline
 * against answers recorded from Brreg (src/test/recording/record-brreg.py; sole proprietorships redacted) and compared
 * with golden streams in src/test/resources/golden/<specification>/. The golden files pin the behaviour of the code as
 * it was recorded, defects included: a change to them is a change of behaviour and needs its reason.
 *
 * Each run is made from two sources (SpecificationSource): the JSON example, and the example's text in
 * data-collector-dsl, read into the model and lowered to the engine's nodes. Both give the same golden files.
 *
 * Each recording ends where the iteration limit stops the run, so no request goes beyond it. The limit counts both
 * pages and entries (ParallelHandler: the count starts at -1 and adds one for each page and one for each entry, on the
 * thread that fans out), so with pages of 20 entries, pages(k) = 21 * k publishes k whole pages, then fetches page
 * k + 1 and cuts it before its first entry. Resume is a stop and a continue on the same store: the two runs together
 * must publish exactly what one run does.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class BrregGoldenRunTest {

    static final Path REPOSITORY = repository();
    static final Path GOLDEN = Path.of("src/test/resources/golden");

    // the iteration limit that publishes k whole pages of 20 entries and stops at the first entry of the next page
    static int pages(int k) {
        return 21 * k;
    }

    @Inject
    TestServer testServer;

    static Path repository() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isDirectory(dir.resolve("examples").resolve("specs"))) {
                return dir;
            }
        }
        throw new IllegalStateException("examples/specs not found above " + Path.of("").toAbsolutePath());
    }

    Map<String, String> configuration(String recording) {
        return Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://data.brreg.no", recording));
    }

    // one run on a given store, which stays open; null for no iteration limit
    void run(SpecificationSource source, String specification, String recording, ContentStore contentStore,
             Integer stopAtNumberOfIterations) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(source.example(specification))
                .configuration(configuration(recording))
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        if (stopAtNumberOfIterations != null) {
            builder.stopAtNumberOfIterations(stopAtNumberOfIterations);
        }
        builder.build().run();
    }

    ContentStore store(String recording) {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration(recording));
    }

    static void assertNoMiss(String recording) {
        List<String> misses = RecordedSource.requests(recording).stream().filter(line -> line.startsWith("MISS ")).toList();
        assertTrue(misses.isEmpty(), "requests the recording has no answer for: " + misses);
    }

    static void assertGolden(ContentStore contentStore, String topic, String specification, String file) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, topic), GOLDEN.resolve(specification).resolve(file));
    }

    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void enhetsregisteretTest(SpecificationSource source) throws Exception {
        RecordedSource.reset("brreg-enheter");
        try (ContentStore contentStore = store("brreg-enheter")) {
            run(source, "enhetsregisteret-test", "brreg-enheter", contentStore, pages(3));
            assertNoMiss("brreg-enheter");
            assertEquals(4, RecordedSource.requests("brreg-enheter").size(), "pages 0..3, each once");
            assertGolden(contentStore, "enhetsregister", "enhetsregisteret-test", "stream.txt");
            assertGolden(contentStore, "enhetsregister-pages", "enhetsregisteret-test", "pages.txt");
        }
    }

    // resumes by page: the first run publishes page 0 and stops at page 1; the second starts at page 1
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void enhetsregisteretTestStopAndContinue(SpecificationSource source) throws Exception {
        RecordedSource.reset("brreg-enheter");
        try (ContentStore contentStore = store("brreg-enheter")) {
            run(source, "enhetsregisteret-test", "brreg-enheter", contentStore, pages(1));
            run(source, "enhetsregisteret-test", "brreg-enheter", contentStore, pages(2));
            assertNoMiss("brreg-enheter");
            assertGolden(contentStore, "enhetsregister", "enhetsregisteret-test", "stream.txt");
            assertGolden(contentStore, "enhetsregister-pages", "enhetsregisteret-test", "pages.txt");
        }
    }

    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void enhetsregisteretUpdates(SpecificationSource source) throws Exception {
        RecordedSource.reset("brreg-updates");
        try (ContentStore contentStore = store("brreg-updates")) {
            run(source, "enhetsregisteret-updates", "brreg-updates", contentStore, pages(2));
            assertNoMiss("brreg-updates");
            assertEquals(1 + 3 + 40, RecordedSource.requests("brreg-updates").size(),
                    "the first position, three pages and the documents of the two published pages, each once");
            assertGolden(contentStore, "enhetsregister-update", "enhetsregisteret-updates", "stream.txt");
            assertGolden(contentStore, "enhetsregister-update-pages", "enhetsregisteret-updates", "pages.txt");
        }
    }

    // resumes by entry position: the second run asks for the page after the last position, which is recorded
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void enhetsregisteretUpdatesStopAndContinue(SpecificationSource source) throws Exception {
        RecordedSource.reset("brreg-updates");
        try (ContentStore contentStore = store("brreg-updates")) {
            run(source, "enhetsregisteret-updates", "brreg-updates", contentStore, pages(1));
            run(source, "enhetsregisteret-updates", "brreg-updates", contentStore, pages(1));
            assertNoMiss("brreg-updates");
            assertGolden(contentStore, "enhetsregister-update", "enhetsregisteret-updates", "stream.txt");
            assertGolden(contentStore, "enhetsregister-update-pages", "enhetsregisteret-updates", "pages.txt");
        }
    }

    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void enhetsregisteretDownload(SpecificationSource source) throws Exception {
        RecordedSource.reset("brreg-download");
        try (ContentStore contentStore = store("brreg-download")) {
            run(source, "enhetsregisteret-download", "brreg-download", contentStore, null);
            assertNoMiss("brreg-download");
            assertEquals(List.of("GET /enhetsregisteret/api/enheter/lastned"), RecordedSource.requests("brreg-download"));
            assertGolden(contentStore, "enhetsregister", "enhetsregisteret-download", "stream.txt");
        }
    }

    // without a paginate there is no resume mark: the second run asks for the whole file again, and the positions the
    // first run committed are not written twice
    @ParameterizedTest
    @EnumSource(SpecificationSource.class)
    void enhetsregisteretDownloadStopAndContinue(SpecificationSource source) throws Exception {
        RecordedSource.reset("brreg-download");
        try (ContentStore contentStore = store("brreg-download")) {
            run(source, "enhetsregisteret-download", "brreg-download", contentStore, 11);
            long published = StreamSnapshot.read(contentStore, "enhetsregister").lines().filter(line -> line.startsWith("position ")).count();
            assertEquals(11, published, "the limit counts the entries: 11 are published, of 30");
            run(source, "enhetsregisteret-download", "brreg-download", contentStore, null);
            assertNoMiss("brreg-download");
            assertEquals(List.of("GET /enhetsregisteret/api/enheter/lastned", "GET /enhetsregisteret/api/enheter/lastned"),
                    RecordedSource.requests("brreg-download"));
            assertGolden(contentStore, "enhetsregister", "enhetsregisteret-download", "stream.txt");
        }
    }
}
