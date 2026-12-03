package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.api.node.builder.NodeBuilder;
import io.descoped.dc.api.node.builder.ParallelBuilder;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.content.RefusingContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.LongStream;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.regex;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A stream is durable: a worker that is stopped and resumed, however it resumes, writes every entry once, in order,
 * and every complete page once; a page is committed only when it is complete (#71, #72). Where the stops land does
 * not matter: the result must be the same.
 */
@ExtendWith(TestServerExtension.class)
class DurableStreamTest {

    static final int ENTRIES = 3000;
    static final Map<String, String> CONFIGURATION = Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory");

    @Inject
    TestServer testServer;

    // the page's position is the position of its first entry; the page size is 10
    SpecificationBuilder specification(String resumeExpression, NodeBuilder... entrySteps) {
        return specification(resumeExpression, 10, ENTRIES, entrySteps);
    }

    SpecificationBuilder specification(String resumeExpression, int pageSize, int stopAt, NodeBuilder... entrySteps) {
        return Specification.start("durable", "pages", "loop")
                .configure(context()
                        .topic("durable")
                        .header("accept", "application/xml")
                        .variable("nextPosition", resumeExpression))
                .function(paginate("loop")
                        .variable("fromPosition", "${nextPosition}")
                        .addPageContent("fromPosition")
                        .iterate(execute("page"))
                        .prefetchThreshold(15)
                        .until(whenVariableIsNull("nextPosition")))
                .function(get("page")
                        .url(testServer.testURL("/api/events?position=${fromPosition}&pageSize=" + pageSize + "&stopAt=" + stopAt))
                        .pipe(sequence(xpath("/feed/entry"))
                                .expected(xpath("/entry/id")))
                        .pipe(nextPage()
                                .output("nextPosition", regex(xpath("/feed/link[@rel=\"next\"]/@href"), "(?<=[?&]position=)[^&]*")))
                        .pipe(entry(entrySteps))
                        .returnVariables("nextPosition"));
    }

    static ParallelBuilder entry(NodeBuilder... entrySteps) {
        ParallelBuilder entry = parallel(xpath("/feed/entry")).variable("position", xpath("/entry/id"));
        for (NodeBuilder step : entrySteps) {
            entry.pipe(step);
        }
        return entry.pipe(publish("${position}"));
    }

    Worker worker(String resumeExpression, ContentStore contentStore) {
        return Worker.newBuilder()
                .specification(specification(resumeExpression, addContent("${position}", "entry")))
                .configuration(CONFIGURATION)
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .build();
    }

    void stopAndResume(String resumeExpression) throws Exception {
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", CONFIGURATION);
        try {
            for (int stop = 0; stop < 3; stop++) {
                Worker worker = worker(resumeExpression, contentStore);
                CompletableFuture<?> run = worker.runAsync();
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(300));
                worker.terminate();
                try {
                    run.get(30, TimeUnit.SECONDS);
                } catch (ExecutionException _) {
                    // canceled
                }
                // what the stopped run buffered and did not publish is gone (#72)
                assertEquals(0, contentStore.monitor().build().activePositionCount, "positions left buffered");
            }
            worker(resumeExpression, contentStore).run();

            // the feed gives a whole page of 10 from any position below its end (stopAt) and nothing from there on, and
            // a resumed run's pages start wherever it resumed. So the last page starts somewhere in ENTRIES - 10 ..
            // ENTRIES - 1, and the stream ends between ENTRIES - 1 (a run resumed on a multiple of 10) and ENTRIES + 8
            List<Long> entries = positions(contentStore, "durable");
            long last = entries.isEmpty() ? 0 : entries.getLast();
            assertTrue(last >= ENTRIES - 1, () -> "the stream reaches its end: " + difference(entries));
            assertEquals(LongStream.rangeClosed(1, last).boxed().toList(), entries, () -> "every entry once, in order: " + difference(entries));

            List<Long> pages = positions(contentStore, "durable-pages");
            for (int i = 1; i < pages.size(); i++) {
                long previous = pages.get(i - 1);
                long page = pages.get(i);
                assertTrue(page > previous, () -> "every complete page once, in order: " + previous + " then " + page);
            }
            // the stream ends with its last complete page, so a page that lost its last entry cannot hide behind the bound
            assertEquals(pages.getLast() + 9, last, () -> "the stream ends with its last complete page: " + difference(entries));
            assertEquals(1L, pages.getFirst());
            assertTrue(pages.getLast() <= last, () -> "no empty page: " + pages.getLast() + " after the last entry " + last);
        } finally {
            contentStore.close();
        }
    }

    static String difference(List<Long> positions) {
        TreeMap<Long, Integer> counts = new TreeMap<>();
        positions.forEach(position -> counts.merge(position, 1, Integer::sum));
        long last = positions.isEmpty() ? 0 : positions.getLast();
        List<Long> missing = LongStream.rangeClosed(1, last).filter(position -> !counts.containsKey(position)).boxed().toList();
        List<Long> twice = counts.entrySet().stream().filter(entry -> entry.getValue() > 1).map(Map.Entry::getKey).toList();
        List<String> backwards = new ArrayList<>();
        for (int i = 1; i < positions.size(); i++) {
            if (positions.get(i) < positions.get(i - 1)) {
                backwards.add(positions.get(i - 1) + "->" + positions.get(i));
            }
        }
        return "messages " + positions.size() + ", missing " + missing + ", twice " + twice  + ", backwards " + backwards;
    }

    static List<Long> positions(ContentStore contentStore, String topic) throws InterruptedException {
        List<Long> positions = new ArrayList<>();
        ContentStreamConsumer consumer = contentStore.contentStream().consumer(topic);
        ContentStreamBuffer buffer;
        while ((buffer = consumer.receive(1, TimeUnit.SECONDS)) != null) {
            positions.add(Long.parseLong(buffer.position()));
        }
        return positions;
    }

    // a run the iteration limit stops is a stop like any other: the page it cut is not complete, so it is not committed,
    // and the next run writes the rest of it. The limit counts pages and entries (ParallelHandler), so 26 cuts the third
    // page of ten after four entries, and 22 cuts a page before its first entry.
    void cutByTheIterationLimitAndResume(String resumeExpression) throws Exception {
        int stopAt = 100;
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", CONFIGURATION)) {
            for (Integer limit : new Integer[]{26, 22, null}) {
                Worker.WorkerBuilder builder = Worker.newBuilder()
                        .specification(specification(resumeExpression, 10, stopAt, addContent("${position}", "entry")))
                        .configuration(CONFIGURATION)
                        .contentStore(contentStore)
                        .keepContentStoreOpenOnWorkerCompletion(true);
                if (limit != null) {
                    builder.stopAtNumberOfIterations(limit);
                }
                builder.build().run();
            }
            List<Long> entries = positions(contentStore, "durable");
            long last = entries.isEmpty() ? 0 : entries.getLast();
            assertTrue(last >= stopAt, () -> "the stream reaches its end: " + difference(entries));
            assertEquals(LongStream.rangeClosed(1, last).boxed().toList(), entries, () -> "every entry once, in order: " + difference(entries));
            List<Long> pages = positions(contentStore, "durable-pages");
            for (int i = 1; i < pages.size(); i++) {
                long previous = pages.get(i - 1);
                long page = pages.get(i);
                assertTrue(page > previous, () -> "every complete page once, in order: " + previous + " then " + page);
            }
        }
    }

    @Test
    void thatARunCutByTheIterationLimitResumesAfterTheLastEntry() throws Exception {
        cutByTheIterationLimitAndResume("${cast.toLong(contentStream.lastOrInitialPosition(0)) + 1}");
    }

    @Test
    void thatARunCutByTheIterationLimitResumesAtTheNextPage() throws Exception {
        cutByTheIterationLimitAndResume("${cast.toLong(contentStream.lastOrInitialPagePosition(-9)) + 10}");
    }

    @Test
    void thatARunCutByTheIterationLimitResumesAtTheLastPage() throws Exception {
        cutByTheIterationLimitAndResume("${cast.toLong(contentStream.lastOrInitialPagePosition(1))}");
    }

    // the case stopAndResume allows for: a run on a multiple of 10 ends at ENTRIES - 1, as its next page is empty
    @Test
    void thatARunFromAMultipleOfTenEndsOneBeforeTheFeedsEnd() throws Exception {
        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", CONFIGURATION)) {
            worker(String.valueOf(ENTRIES - 10), contentStore).run();
            assertEquals(LongStream.rangeClosed(ENTRIES - 10, ENTRIES - 1).boxed().toList(), positions(contentStore, "durable"));
        }
    }

    @Test
    void thatAResumeAfterTheLastEntryIsDurable() throws Exception {
        stopAndResume("${cast.toLong(contentStream.lastOrInitialPosition(0)) + 1}");
    }

    @Test
    void thatAResumeAtTheNextPageIsDurable() throws Exception {
        stopAndResume("${cast.toLong(contentStream.lastOrInitialPagePosition(-9)) + 10}");
    }

    @Test
    void thatAResumeAtTheLastPageIsDurable() throws Exception {
        stopAndResume("${cast.toLong(contentStream.lastOrInitialPagePosition(1))}");
    }

    // the source's last page grows between runs, and the specification resumes on it: the entries it gained are
    // written, the ones the earlier run committed are not (a page at position 21 holds 21-30, then 21-40)
    @Test
    void thatAGrownLastPageKeepsItsNewEntries() throws InterruptedException {
        String resumeOnTheLastPage = "${cast.toLong(contentStream.lastOrInitialPagePosition(1))}";
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", CONFIGURATION);
        try {
            for (int[] pageSizeAndStopAt : new int[][]{{10, 25}, {20, 45}}) {
                Worker.newBuilder()
                        .specification(specification(resumeOnTheLastPage, pageSizeAndStopAt[0], pageSizeAndStopAt[1],
                                addContent("${position}", "entry")))
                        .configuration(CONFIGURATION)
                        .contentStore(contentStore)
                        .keepContentStoreOpenOnWorkerCompletion(true)
                        .build()
                        .run();
            }
            List<Long> entries = positions(contentStore, "durable");
            assertEquals(LongStream.rangeClosed(1, 60).boxed().toList(), entries, () -> "every entry once, in order: " + difference(entries));
            assertEquals(List.of(1L, 11L, 21L, 41L), positions(contentStore, "durable-pages"));
        } finally {
            contentStore.close();
        }
    }

    @Test
    void thatAFailedPageIsNotCommitted() throws InterruptedException {
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", CONFIGURATION);
        try {
            Worker worker = Worker.newBuilder()
                    // each entry buffers its content, then fails
                    .specification(specification("1", addContent("${position}", "entry"), get("entry")
                            .url(testServer.testURL("/api/does-not-exist"))
                            .validate(status().successRange(200, 299))))
                    .configuration(Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory",
                            "data.collector.http.request.napOnRetryInMillis", "1"))
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build();
            assertThrows(RuntimeException.class, worker::run);
            assertTrue(positions(contentStore, "durable-pages").isEmpty());
            assertTrue(positions(contentStore, "durable").isEmpty());
            // the failed run's buffered content is gone, so a later run never publishes it (#72)
            assertEquals(0, contentStore.monitor().build().activePositionCount, "positions left buffered");
        } finally {
            contentStore.close();
        }
    }

    // the store fails at position 25, as rawdata-client does when its store is unreachable or a publish is over its
    // limits: the run writes exactly 1-24 and nothing after, so a run resumed after its last entry writes 25 and every
    // entry once (before #78, it went on with 26, and the resumed run started at 27)
    @Test
    void thatNothingIsPublishedAfterARefusedPublish() throws Throwable {
        ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", CONFIGURATION);
        try {
            String resumeAfterTheLastEntry = "${cast.toLong(contentStream.lastOrInitialPosition(0)) + 1}";
            assertThrows(RuntimeException.class,
                    worker(resumeAfterTheLastEntry, 60, RefusingContentStore.refusingFrom(contentStore, "durable", "25"))::run);
            // the topic is read once, below, so here only its last position: the rest of the test shows 1-24 are there once
            assertEquals("24", contentStore.lastPosition("durable"), "exactly the positions before the refused one");

            worker(resumeAfterTheLastEntry, 60, contentStore).run();
            // the feed gives a whole page from any position before its end, so the resumed run ends a few entries
            // after 60
            List<Long> entries = positions(contentStore, "durable");
            long last = entries.isEmpty() ? 0 : entries.getLast();
            assertTrue(last >= 60, () -> "the stream reaches its end: " + difference(entries));
            assertEquals(LongStream.rangeClosed(1, last).boxed().toList(), entries, () -> "every entry once, in order: " + difference(entries));
        } finally {
            contentStore.close();
        }
    }

    Worker worker(String resumeExpression, int stopAt, ContentStore contentStore) {
        return Worker.newBuilder()
                .specification(specification(resumeExpression, 10, stopAt, addContent("${position}", "entry")))
                .configuration(CONFIGURATION)
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .build();
    }

}
