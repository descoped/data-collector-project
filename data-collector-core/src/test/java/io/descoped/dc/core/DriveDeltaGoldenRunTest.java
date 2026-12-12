package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden run of drive-delta-spec.dc, unedited, against a delta of a drive simulated from the public documentation of
 * Microsoft Graph's driveItem delta (recorded/drive-delta): its pages are linked by @odata.nextLink, and the last one
 * gives @odata.deltaLink, which the feed carries. The first pass lists the drive's six items on two pages and ends with
 * the delta link; then the drive changes (a file edited, one deleted, one added, and their folder with them), and the
 * next pass asks the carried link alone, which gives those four changes and the next delta link. In
 * recorded/drive-delta-resync that next delta link has expired when a third run asks it: the source answers 410, and
 * the feed lists the drive again from its start in a new pass, which writes every item it gives again. Each run is the
 * example's text (SpecificationSource), read into the model.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class DriveDeltaGoldenRunTest {

    static final String RECORDING = "drive-delta";
    static final String EXAMPLE = "drive-delta";
    static final Path GOLDEN = Path.of("src/test/resources/golden/drive-delta");
    static final String DELTA = "GET /v1.0/drives/drive-1/root/delta";

    @Inject
    TestServer testServer;

    static final String RESYNC = "drive-delta-resync";

    Map<String, String> configuration() {
        return configuration(RECORDING);
    }

    Map<String, String> configuration(String recording) {
        return Map.of(
                "content.store", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://graph.microsoft.com",
                        recording));
    }

    ContentStore store() {
        return ContentStoreInitializer.open("rawdata", configuration());
    }

    // one run on a given store, which stays open; null for no entry limit
    void run(ContentStore contentStore, Integer limit) {
        run(contentStore, limit, RECORDING);
    }

    void run(ContentStore contentStore, Integer limit, String recording) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.model(
                        SpecificationSource.REPOSITORY.resolve("examples/specs/" + EXAMPLE + "-spec.dc")))
                .configuration(configuration(recording))
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        ExampleSettings.apply(builder, EXAMPLE, limit);
        CompiledRun.run(builder.build());
    }

    static void assertNoMiss() {
        List<String> misses = RecordedSource.requests(RECORDING).stream().filter(line -> line.startsWith("MISS "))
                .toList();
        assertTrue(misses.isEmpty(), "requests the recording has no answer for: " + misses);
    }

    static void assertGolden(ContentStore contentStore) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "drive-changes"), GOLDEN.resolve("stream.txt"));
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "drive-changes-pages"),
                GOLDEN.resolve("pages.txt"));
    }

    // the first pass, then the drive changes, then the pass from the carried delta link
    @Test
    @Timeout(60)
    void driveDelta() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(contentStore, null);
            assertEquals(List.of(DELTA, DELTA + "?token=page-2"), RecordedSource.requests(RECORDING));
            run(contentStore, null);
            assertNoMiss();
            assertEquals(List.of(DELTA, DELTA + "?token=page-2", DELTA + "?token=delta-1"),
                    RecordedSource.requests(RECORDING), "the second pass asks the carried delta link alone");
            assertGolden(contentStore);
        }
    }

    // the delta link delta-2 has expired when the third run asks it: 410, and the drive is listed again from its start
    // in a pass that replaces the refused one; the page topic says the source started over
    @Test
    @Timeout(60)
    void driveDeltaResync() throws Exception {
        RecordedSource.reset(RESYNC);
        try (ContentStore contentStore = ContentStoreInitializer.open("rawdata", configuration(RESYNC))) {
            run(contentStore, null, RESYNC);
            run(contentStore, null, RESYNC);
            run(contentStore, null, RESYNC);

            assertEquals(List.of(DELTA, DELTA + "?token=page-2", DELTA + "?token=delta-1", DELTA + "?token=delta-2",
                    DELTA), RecordedSource.requests(RESYNC));
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "drive-changes"),
                    GOLDEN.resolve("resync-stream.txt"));
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "drive-changes-pages"),
                    GOLDEN.resolve("resync-pages.txt"));
        }
    }

    // the first pass stopped after two items, in its first page, and resumed: the delta link is carried as one pass
    // carries it, and the stream and the pages are those of the runs that did not stop
    @Test
    @Timeout(60)
    void driveDeltaStopAndContinue() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(contentStore, 2);
            run(contentStore, null);
            run(contentStore, null);
            assertNoMiss();
            assertEquals(DELTA + "?token=delta-1", RecordedSource.requests(RECORDING).getLast());
            assertGolden(contentStore);
        }
    }
}
