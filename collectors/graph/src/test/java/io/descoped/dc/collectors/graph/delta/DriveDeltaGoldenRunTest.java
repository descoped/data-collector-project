package io.descoped.dc.collectors.graph.delta;

import io.descoped.dc.collectors.graph.Graph;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.simulator.RecordedSource;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of drive-delta-spec.dc, unedited, against a delta of a drive simulated from the public documentation of
 * Microsoft Graph's driveItem delta (recorded/drive-delta): its pages are linked by @odata.nextLink, and the last one
 * gives @odata.deltaLink, which the feed carries. The first pass lists the drive's six items on two pages and ends with
 * the delta link; then the drive changes (a file edited, one deleted, one added, and their folder with them), and the
 * next pass asks the carried link alone, which gives those four changes and the next delta link. In
 * recorded/drive-delta-resync that next delta link has expired when a third run asks it: the source answers 410, and
 * the feed lists the drive again from its start in a new pass, which writes every item it gives again.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class DriveDeltaGoldenRunTest {

    static final String SPEC = "drive-delta";
    static final String RECORDING = "drive-delta";
    static final String RESYNC = "drive-delta-resync";
    static final String TOPIC = "drive-changes";
    static final Path GOLDEN = Path.of("src/test/resources/golden");
    static final String DELTA = "GET /v1.0/drives/drive-1/root/delta";

    static RecordedSource recording(String name) {
        return RecordedSource.of(Path.of("src/test/resources/recorded").resolve(name), Graph.ORIGIN);
    }

    // the stream and its pages, in the golden files stream.txt and pages.txt of the run's own folder
    static void assertGolden(SpecificationCase engineCase, String folder) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC),
                GOLDEN.resolve(folder).resolve("stream.txt"));
        StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC + "-pages"),
                GOLDEN.resolve(folder).resolve("pages.txt"));
    }

    // the first pass, then the drive changes, then the pass from the carried delta link
    @Test
    @Timeout(60)
    void driveDelta() throws Exception {
        RecordedSource graph = recording(RECORDING);
        try (SpecificationCase engineCase = SpecificationCase.open().serve(graph)) {
            engineCase.run(Graph.spec(SPEC)).assertCompleted();
            assertEquals(List.of(DELTA, DELTA + "?token=page-2"), graph.requests());
            engineCase.run(Graph.spec(SPEC)).assertCompleted();
            assertEquals(List.of(), graph.misses(), "requests the recording has no answer for");
            assertEquals(List.of(DELTA, DELTA + "?token=page-2", DELTA + "?token=delta-1"), graph.requests(),
                    "the second pass asks the carried delta link alone");
            assertGolden(engineCase, SPEC);
        }
    }

    // the delta link delta-2 has expired when the third run asks it: 410, and the drive is listed again from its start
    // in a pass that replaces the refused one; the page topic says the source started over
    @Test
    @Timeout(60)
    void driveDeltaResync() throws Exception {
        RecordedSource graph = recording(RESYNC);
        try (SpecificationCase engineCase = SpecificationCase.open().serve(graph)) {
            engineCase.run(Graph.spec(SPEC)).assertCompleted();
            engineCase.run(Graph.spec(SPEC)).assertCompleted();
            engineCase.run(Graph.spec(SPEC)).assertCompleted();

            assertEquals(List.of(DELTA, DELTA + "?token=page-2", DELTA + "?token=delta-1", DELTA + "?token=delta-2",
                    DELTA), graph.requests());
            assertGolden(engineCase, RESYNC);
        }
    }

    // the first pass stopped after two items, in its first page, and resumed: the delta link is carried as one pass
    // carries it, and the stream and the pages are those of the runs that did not stop
    @Test
    @Timeout(60)
    void driveDeltaStopAndContinue() throws Exception {
        RecordedSource graph = recording(RECORDING);
        try (SpecificationCase engineCase = SpecificationCase.open().serve(graph)) {
            engineCase.limit(2).run(Graph.spec(SPEC));
            engineCase.noLimit().run(Graph.spec(SPEC)).assertCompleted();
            engineCase.run(Graph.spec(SPEC)).assertCompleted();
            assertEquals(List.of(), graph.misses(), "requests the recording has no answer for");
            assertEquals(DELTA + "?token=delta-1", graph.requests().getLast());
            assertGolden(engineCase, SPEC);
        }
    }
}
