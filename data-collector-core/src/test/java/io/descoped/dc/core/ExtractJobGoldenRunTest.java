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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden run of extract-job-spec.dc, unedited, against a recorded, made-up customer register of Acme
 * (recorded/extract-job). A journey by requests makes an extract job from a change number, the specification's
 * parameter fromChange, reads the job's id from the answer and hands it over to a feed. The journey's records in the
 * page topic say what it has done, so a later run never makes the job again. The feed counts its batches itself
 * (next batch = batch + 1), asks for a batch again while it answers 404 (the job's first batch is not ready at first),
 * and calls a lookup with each item's key, its customer id. The batch with no customers ends it. From change 0 the job
 * has the 10 customers, 4 to a batch; from change 7, a value the task gives the parameter, it has 3.
 *
 * Each run takes the example's text (SpecificationSource), read into the model.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class ExtractJobGoldenRunTest {

    static final String RECORDING = "extract-job";
    static final String EXAMPLE = "extract-job";
    static final Path GOLDEN = Path.of("src/test/resources/golden/extract-job");
    static final List<String> CUSTOMERS = List.of("c-1001", "c-1002", "c-1003", "c-1004", "c-1005", "c-1006",
            "c-1007", "c-1008", "c-1009", "c-1010");

    @Inject
    TestServer testServer;

    Map<String, String> configuration() {
        return Map.of(
                "content.store", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://api.acme.example.com", RECORDING));
    }

    ContentStore store() {
        return ContentStoreInitializer.open("rawdata", configuration());
    }

    // one run on a given store, which stays open; null for no iteration limit
    void run(ContentStore contentStore, Integer stopAtNumberOfIterations, Map<String, String> parameters) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.example(EXAMPLE))
                .configuration(configuration())
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true);
        parameters.forEach(builder::parameter);
        ExampleSettings.apply(builder, EXAMPLE, stopAtNumberOfIterations);
        CompiledRun.run(builder.build());
    }

    static void assertNoMiss() {
        List<String> misses = RecordedSource.requests(RECORDING).stream().filter(line -> line.startsWith("MISS ")).toList();
        assertTrue(misses.isEmpty(), "requests the recording has no answer for: " + misses);
    }

    // the stream and its pages, in the golden files stream.txt and pages.txt with the run's own prefix
    static void assertGolden(ContentStore contentStore, String prefix) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "acme-customers"), GOLDEN.resolve(prefix + "stream.txt"));
        StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "acme-customers-pages"), GOLDEN.resolve(prefix + "pages.txt"));
    }

    // The requests of a whole run, sorted: the lookups of a batch's customers run at the same time
    static List<String> requests(String job, int fromChange, List<List<String>> batches, boolean notReadyOnce) {
        List<String> requests = new ArrayList<>();
        requests.add("GET /v1/extracts?from-change=" + fromChange);
        if (notReadyOnce) {
            requests.add("GET /v1/extracts/" + job + "/batches/0");
        }
        for (int batch = 0; batch < batches.size(); batch++) {
            requests.add("GET /v1/extracts/" + job + "/batches/" + batch);
            batches.get(batch).forEach(customer -> requests.add("GET /v1/customers/" + customer));
        }
        return requests.stream().sorted().toList();
    }

    static List<String> sortedRequests() {
        return RecordedSource.requests(RECORDING).stream().sorted().toList();
    }

    // from change 0: the job's first batch answers 404 once, is asked again a second later, and then the three batches
    // of 4, 4 and 2 customers and the empty one that ends the feed
    @Test
    @Timeout(60)
    void extractJob() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(contentStore, null, Map.of());
            assertNoMiss();
            assertEquals(requests("j-0001", 0, List.of(CUSTOMERS.subList(0, 4), CUSTOMERS.subList(4, 8),
                    CUSTOMERS.subList(8, 10), List.of()), true), sortedRequests());
            assertGolden(contentStore, "");
        }
    }

    // The limit counts each batch and each customer: 7 publishes the first batch and cuts the second after two of its
    // customers. The journey handed over before the limit cut the run, so the second run makes no job: it sends none
    // of the journey's requests, its steps run on the answer the hand-over kept, and the feed resumes at the batch after
    // the last one kept, and finds the customers written. The job is made once; the stream is that of one whole run,
    // and the pages hold the second run's records of the journey after the first run's
    @Test
    @Timeout(60)
    void extractJobStopAndContinue() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(contentStore, 7, Map.of());
            int firstRun = RecordedSource.requests(RECORDING).size();
            run(contentStore, null, Map.of());
            assertNoMiss();
            List<String> requests = RecordedSource.requests(RECORDING);
            List<String> secondRun = requests.subList(firstRun, requests.size());
            assertEquals(1, requests.stream().filter(line -> line.startsWith("GET /v1/extracts?")).count(),
                    "the job is made once");
            assertEquals("GET /v1/extracts/j-0001/batches/1", secondRun.getFirst());
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "acme-customers"), GOLDEN.resolve("stream.txt"));
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "acme-customers-pages"),
                    GOLDEN.resolve("resumed-pages.txt"));
        }
    }

    // a value the task gives the parameter fromChange wins over its default: from change 7, a job of 3 customers in
    // one batch, then the empty one
    @Test
    @Timeout(60)
    void extractJobFromAChange() throws Exception {
        RecordedSource.reset(RECORDING);
        try (ContentStore contentStore = store()) {
            run(contentStore, null, Map.of("fromChange", "7"));
            assertNoMiss();
            assertEquals(requests("j-0002", 7, List.of(List.of("c-1003", "c-1007", "c-1010"), List.of()), false),
                    sortedRequests());
            assertGolden(contentStore, "from-change-7-");
        }
    }
}
