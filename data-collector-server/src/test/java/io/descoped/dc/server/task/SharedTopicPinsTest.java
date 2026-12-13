package io.descoped.dc.server.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.health.HealthWorkerHistoryResource;
import io.descoped.dc.server.SpecificationTexts;
import io.descoped.dc.server.base.health.HealthResourceFactory;
import io.descoped.dc.server.content.ContentStoreComponent;
import io.descoped.dc.server.integrity.IntegrityCheckService;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.Sites;
import io.descoped.dc.testkit.simulator.RecordedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.SimulatedSite;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Finding K2 (plan rows 0.5c and 0.6): the server gives every task the same store and the store keys what it buffers
 * by topic, so a topic has one writer. A second specification on a topic a running one writes to is refused, as a
 * second run of the same specification is. Before, both ran, and the first to end discarded what the other had
 * buffered.
 *
 * The slow specification buffers "entry" at position 1 and then asks for a document, whose answer the recorded source
 * holds back. Meanwhile the quick one, on the same topic, is refused. Then the answer is released: the slow one buffers
 * "doc" and publishes position 1 with both. When it has ended, the topic is free and the quick one runs.
 *
 * The topic is the one the values of the specification's parameters fill in: a specification whose topic is a
 * parameter is refused on the topic that is written, and runs on another at the same time.
 */
@ExtendWith(TestServerExtension.class)
class SharedTopicPinsTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    static final String RECORDING = "shared-topic";
    static final String TOPIC = "k2";
    static final String SLOW = "K2-SLOW";
    static final String QUICK = "K2-QUICK";
    static final String NAMED = "K2-NAMED";
    static final String ENTRY = "entry";
    static final String CRAWL = "K2-CRAWL";
    static final String SITE = "https://www.site.test";

    @Inject
    TestServer testServer;

    // the recording and a site, on a host of the test's own, closed after it
    final RecordedSource recording = RecordedSource.of(Path.of("src/test/resources/recorded", RECORDING));
    final SimulatedSite site = new SimulatedSite();
    @AutoClose
    final SourceHost host = SourceHost.start().serve(RECORDING, recording).serve(Sites.NAME, site);

    String url(String target) {
        return host.url(RECORDING) + target;
    }

    Specification slow() {
        return SpecificationTexts.read("""
                specification K2-SLOW "held back at its document" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "k2"

                  get list "%s" {
                    items jq '.items[]' key jq '.id' {
                      store entry
                      call doc()
                    }
                  }

                  get doc "%s" {
                    store doc
                  }
                }
                """.formatted(url("/list/1"), url("/doc")));
    }

    Specification quick() {
        return SpecificationTexts.read("""
                specification K2-QUICK "from start to end at once" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "k2"

                  get list "%s" {
                    items jq '.items[]' key jq '.id' {
                      store entry
                    }
                  }
                }
                """.formatted(url("/list/2")));
    }

    // a specification whose topic is its parameter name, k2 by default
    Specification named() {
        return SpecificationTexts.read("""
                specification K2-NAMED "its topic a parameter" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "${name}"
                  parameter name = "k2"

                  get list "%s" {
                  }
                }
                """.formatted(url("/list/2")));
    }

    // a specification whose topic is the page topic of the others
    Specification onThePageTopic() {
        return SpecificationTexts.read("""
                specification K2-PAGES "on the page topic" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "k2-pages"

                  get list "%s" {
                  }
                }
                """.formatted(url("/list/2")));
    }

    static boolean awaitEnd(WorkerService workerService, String specificationId) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (workerService.list().stream().anyMatch(task -> task.specificationId.equals(specificationId))) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
        }
        return true;
    }

    // each position's content keys, in the order of the stream
    static Map<String, List<String>> contentKeys(String snapshot) {
        Map<String, List<String>> keys = new LinkedHashMap<>();
        String position = null;
        for (String line : snapshot.lines().toList()) {
            if (line.startsWith("position ")) {
                position = line.substring("position ".length());
                keys.put(position, new ArrayList<>());
            } else if (line.startsWith("  content ")) {
                keys.get(position).add(line.split(" ")[3]);
            }
        }
        return keys;
    }

    // a crawl of one page of the simulated site, its topic its parameter name
    Specification crawl() {
        return SpecificationTexts.read("""
                specification K2-CRAWL "a crawl" {
                  uses api 1, crawl 1
                  topic "${name}"
                  parameter name = "k2-crawl"
                  source "%s"

                  crawl site "/" {
                    within "/"
                    follow links to depth 1
                  }
                }
                """.formatted(SITE));
    }

    private static TaskSettings crawlInto(String name, String previous) {
        return new TaskSettings(null, null, null, Map.of("name", name), previous);
    }

    // a recrawl reads the topic previous names: while it runs, no task may write that topic or its page topic
    @Test
    @Timeout(60)
    void thatATaskOnTheTopicARecrawlComparesWithIsRefused() throws Exception {
        site.page(SITE + "/", SimulatedSite.Page.html("<html><body>start</body></html>"));
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .values(testServer.getConfiguration().asMap())
                .value("data.collector.http.host-mapping", Sites.mapping(host, SITE))
                .value("data.collector.limits.crawl-default.spacing", "PT0S")
                .build();
        ContentStoreComponent store = ContentStoreComponent.create(configuration);
        WorkerService workerService = new WorkerService(configuration, HealthResourceFactory.create(), null, store);
        String earlier = "k2-earlier-" + UUID.randomUUID();
        CountDownLatch asked = new CountDownLatch(1);
        CountDownLatch answer = new CountDownLatch(1);
        try {
            assertNotNull(workerService.createOrRejectTask(crawl(), crawlInto(earlier, null)));
            assertTrue(awaitEnd(workerService, CRAWL), "the earlier crawl ends");

            site.onRequest(request -> {
                if (request.url().equals(SITE + "/")) {
                    asked.countDown();
                    try {
                        answer.await(30, TimeUnit.SECONDS);
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                }
            });
            assertNotNull(workerService.createOrRejectTask(crawl(), crawlInto("k2-again-" + UUID.randomUUID(), earlier)));
            assertTrue(asked.await(20, TimeUnit.SECONDS), "the recrawl runs");

            assertNull(workerService.createOrRejectTask(crawl(), crawlInto(earlier, null)),
                    "a task on the topic the recrawl compares with");
            assertNull(workerService.createOrRejectTask(crawl(), crawlInto(earlier + "-pages", null)),
                    "and on its page topic");
            answer.countDown();
            assertTrue(awaitEnd(workerService, CRAWL), "the recrawl ends");
            assertNotNull(workerService.createOrRejectTask(crawl(), crawlInto(earlier, null)), "the topic is free again");
            assertTrue(awaitEnd(workerService, CRAWL));
        } finally {
            answer.countDown();
            workerService.stop();
        }
    }

    // an integrity check or a recovery claims the topics it works on (server-tasks-1): a task on one of them, on its page
    // topic, or a recrawl that compares with one, would be a second writer of a recovery's target or would close the
    // consumer a check reads with
    @Test
    @Timeout(60)
    void thatATaskOnATopicThatACheckOrARecoveryHoldsIsRefused() throws Exception {
        ContentStoreComponent store = ContentStoreComponent.create(testServer.getConfiguration());
        WorkerService workerService = new WorkerService(testServer.getConfiguration(), HealthResourceFactory.create(), null, store);
        try {
            assertTrue(store.topicClaims().claim(Set.of(TOPIC)), "a check or a recovery holds the topic");
            assertNull(workerService.createOrRejectTask(quick(), TaskSettings.DEFAULTS), "a task on the topic it holds");
            assertNull(workerService.createOrRejectTask(named(), new TaskSettings(null, null, null,
                    Map.of("name", "k2-recrawl"), TOPIC)), "and a recrawl that compares with it");
            assertTrue(workerService.list().isEmpty(), "no task runs");

            store.topicClaims().release(Set.of(TOPIC));
            assertNotNull(workerService.createOrRejectTask(quick(), TaskSettings.DEFAULTS), "the topic is free again");
            assertTrue(awaitEnd(workerService, QUICK), "the task ends");
            assertTrue(store.topicClaims().claim(Set.of(TOPIC)), "and the task gives its topics back");
        } finally {
            store.topicClaims().release(Set.of(TOPIC));
            workerService.stop();
        }
    }

    // a running task holds its topic and its page topic against checks and recoveries
    @Test
    @Timeout(60)
    void thatACheckOrARecoveryOnATopicThatARunningTaskWritesIsRefused() throws Exception {
        ScriptedSource.Hold hold = recording.hold("GET", "/doc");
        ContentStoreComponent store = ContentStoreComponent.create(testServer.getConfiguration());
        WorkerService workerService = new WorkerService(testServer.getConfiguration(), HealthResourceFactory.create(), null, store);
        IntegrityCheckService checks = new IntegrityCheckService(testServer.getConfiguration(), store);
        try {
            assertNotNull(workerService.createOrRejectTask(slow(), TaskSettings.DEFAULTS));
            assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "the task waits for its document");

            assertFalse(checks.createJob(TOPIC), "no integrity check of the topic the task writes");
            assertFalse(store.topicClaims().claim(Set.of("other", TOPIC)), "no recovery into it");
            assertFalse(store.topicClaims().claim(Set.of(TOPIC + "-pages")), "nor into its page topic");
            hold.release();
            assertTrue(awaitEnd(workerService, SLOW), "the task ends");
            assertTrue(store.topicClaims().claim(Set.of("other", TOPIC, TOPIC + "-pages")), "and gives its topics back");
        } finally {
            hold.release();
            checks.stop();
            store.topicClaims().release(Set.of("other", TOPIC, TOPIC + "-pages"));
            workerService.stop();
        }
    }

    @Test
    @Timeout(60)
    void thatASecondSpecificationOnATopicThatIsWrittenIsRefused() throws Exception {
        ScriptedSource.Hold hold = recording.hold("GET", "/doc");
        HealthResourceFactory health = HealthResourceFactory.create();
        ContentStoreComponent store = ContentStoreComponent.create(testServer.getConfiguration());
        WorkerService workerService = new WorkerService(testServer.getConfiguration(),health, null, store);
        try {
            assertNotNull(workerService.createOrRejectTask(slow(), TaskSettings.DEFAULTS));
            assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "the slow specification has buffered its entry and waits for its document");

            assertNull(workerService.createOrRejectTask(quick(), TaskSettings.DEFAULTS), "the topic has a writer, so the second specification is refused");
            assertNull(workerService.createOrRejectTask(onThePageTopic(), TaskSettings.DEFAULTS), "and so is one that would write to its page topic");
            assertNull(workerService.createOrRejectTask(named(), TaskSettings.DEFAULTS), "and one whose parameter names the topic");
            assertNull(workerService.createOrRejectTask(named(), new TaskSettings(null, null, null,
                    Map.of("name", "k2-again"), "k2")), "and a recrawl that would compare with the topic being written");
            assertEquals(List.of(SLOW), workerService.list().stream().map(task -> task.specificationId).toList());
            assertNotNull(workerService.createOrRejectTask(named(), new TaskSettings(null, null, null,
                    Map.of("name", "k2-other"), null)), "on another topic, it runs beside the slow one");
            assertTrue(awaitEnd(workerService, NAMED), "the specification on the other topic ends");
            hold.release();
            assertTrue(awaitEnd(workerService, SLOW), "the slow specification ends");

            assertNotNull(workerService.createOrRejectTask(quick(), TaskSettings.DEFAULTS), "the topic is free again");
            assertTrue(awaitEnd(workerService, QUICK), "the quick specification ends");
        } finally {
            // a failure above leaves nothing held and no task running on the shared test server
            hold.release();
            workerService.stop();
        }

        ContentStore contentStore = store.getDelegate();
        Map<String, List<String>> expected = new LinkedHashMap<>();
        expected.put("1", List.of("doc", ENTRY));
        expected.put("2", List.of(ENTRY));
        assertEquals(expected, contentKeys(StreamSnapshot.read(contentStore, TOPIC)), "each position has all it buffered");

        JsonNode history = JSON.valueToTree(health.getHealthResource(HealthWorkerHistoryResource.class).resource());
        // the history lists the latest first
        assertEquals(List.of(QUICK, SLOW, NAMED), history.findValuesAsText("specificationId"));
        assertEquals(List.of("COMPLETED", "COMPLETED", "COMPLETED"), history.findValuesAsText("status"));
    }
}
