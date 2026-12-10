package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerInternals;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden run of changed-records-spec.dc, unedited, against a made-up source of records that gives those changed since
 * a time (recorded/changed-records). The feed carries the time its pass started less ten minutes. Runs at 08:00,
 * 08:04 and 08:08 on the worker's clock: the first asks since the parameter's default, on two pages; the second since
 * 07:50, which gives r2 and r3 again, skipped as the first pass listed them, and r4; the third since 07:54, which gives
 * r2, r3 and r4 again and r3's next version: r2, which only the first pass wrote and the second skipped, is skipped
 * again. Each run is the example's text (SpecificationSource), read into the model.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class ChangedRecordsGoldenRunTest {

    static final String RECORDING = "changed-records";
    static final String EXAMPLE = "changed-records";
    static final Path GOLDEN = Path.of("src/test/resources/golden/changed-records");
    static final String RECORDS = "GET /api/v1/records?changed-since=";
    static final Instant EIGHT = Instant.parse("2026-12-10T08:00:00Z");

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        return Map.of(
                "content.store", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer,
                        "https://records.example.test", RECORDING));
    }

    // one run at a time of the clock, on a store that stays open
    void run(ContentStore contentStore, Instant now) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.example(EXAMPLE))
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        WorkerInternals.clock(builder, Clock.fixed(now, ZoneOffset.UTC));
        ExampleSettings.apply(builder, EXAMPLE, null);
        CompiledRun.run(builder.build());
    }

    @Test
    @Timeout(60)
    void changedRecords() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = ContentStoreInitializer.open("rawdata", configuration())) {
            run(contentStore, EIGHT);
            run(contentStore, EIGHT.plusSeconds(240));
            run(contentStore, EIGHT.plusSeconds(480));

            List<String> requests = RecordedSource.requests(RECORDING);
            assertTrue(requests.stream().noneMatch(line -> line.startsWith("MISS ")), requests::toString);
            assertEquals(List.of(RECORDS + "2026-12-01T00:00:00Z&page=1", RECORDS + "2026-12-01T00:00:00Z&page=2",
                    RECORDS + "2026-12-10T07:50:00Z&page=1", RECORDS + "2026-12-10T07:54:00Z&page=1"), requests);
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "changed-records"),
                    GOLDEN.resolve("stream.txt"));
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "changed-records-pages"),
                    GOLDEN.resolve("pages.txt"));
        }
    }
}
