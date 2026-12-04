package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The baseline of the modernisation plan (row 0.7; row 4.4 holds the engine to it within 10 %): the time and the heap
 * of two runs, measured by hand on one machine, never in CI. Start each test on its own, as below, so it gets its own
 * JVM: in one JVM the first run's heap and warm-up would change the second run's numbers.
 *
 *   ./mvnw -B verify -pl data-collector-core -Dbaseline=true -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dtest='BaselineTest#durableRunOf3000Entries'
 *   ./mvnw -B verify -pl data-collector-core -Dbaseline=true -Dsurefire.failIfNoSpecifiedTests=false \
 *       -Dtest='BaselineTest#tokenStreamedFileAgainstASlowedStore'
 *
 * A run prints "BASELINE <name> millis=<time>": that is the time. For the heap, run it again with a GC log and a
 * small young generation, so the heap is sampled often:
 *
 *   JAVA_TOOL_OPTIONS='-Xmn64m -Xlog:gc,gc+init:file=/tmp/baseline-%p.log' ./mvnw ... (as above)
 *
 * (Surefire's @{argLine} reads POM properties only, so -DargLine does not reach the test JVM; the environment does.)
 * Maven's own JVMs write a log too; the test JVM's is the one whose "Heap Max Capacity" is this module's Surefire
 * -Xmx (see its POM). In it, the largest heap after a collection is what the run held on to, and the largest before one is
 * the peak.
 */
@ExtendWith(TestServerExtension.class)
@EnabledIfSystemProperty(named = "baseline", matches = "true")
class BaselineTest {

    static final int ENTRIES = 3000;
    static final int ITEMS = 20_000;
    static final int PAYLOAD_BYTES = 4096;
    static final long PUBLISH_NAP_MICROS = 500;

    @Inject
    TestServer testServer;

    // a feed of 3000 entries read from the start: pages of 10 entries, each entry's content added and published, to
    // rawdata's memory store
    @Test
    void durableRunOf3000Entries() {
        Map<String, String> configuration = Map.of("content.stream.connector", "rawdata", "rawdata.client.provider", "memory");
        Specification specification = TextModels.read("""
                specification baseline-durable "pages" {
                  topic "baseline-durable"
                  header accept = "application/xml"

                  var nextPosition = ${contentStream.lastOrInitialPosition(1)}

                  paginate loop {
                    cursor fromPosition = nextPosition
                    until nextPosition is null
                    read-ahead 15
                    keep-pages
                    call page()
                  }

                  get page "%s" {
                    items xpath '/feed/entry' key xpath '/entry/id' {
                      store entry
                    }
                    next nextPosition = xpath '/feed/link[@rel="next"]/@href' | regex '(?<=[?&]position=)[^&]*'
                  }
                }
                """.formatted(testServer.testURL("/api/events?position=${fromPosition}&pageSize=10&stopAt=" + ENTRIES)));

        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            long millis = run(specification, configuration, contentStore);
            // the feed gives a whole page from any position below its end, so a run from 1 ends on 3000
            assertEquals(String.valueOf(ENTRIES), contentStore.lastPosition("baseline-durable"));
            System.out.printf("BASELINE durableRunOf3000Entries millis=%d entries=%d%n", millis, ENTRIES);
        }
    }

    // one file of 20 000 items of 4 KB (about 82 MB), streamed by its JSON tokens, each item added and published to a
    // store that takes half a millisecond for every publish. The store discards the content, so the heap is the
    // engine's own
    @Test
    void tokenStreamedFileAgainstASlowedStore() {
        Map<String, String> configuration = Map.of("content.stream.connector", "discarding");
        Specification specification = TextModels.read("""
                specification baseline-token "large array" {
                  topic "baseline-token"

                  get download "%s" {
                    accept 200
                    items json-items key jq '.id' {
                      store item
                    }
                  }
                }
                """.formatted(testServer.testURL("/api/large-array?items=" + ITEMS + "&payloadBytes=" + PAYLOAD_BYTES)));

        AtomicLong publishes = new AtomicLong();
        try (ContentStore discarding = ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", configuration);
             ContentStore slowed = slowed(discarding, publishes)) {
            long millis = run(specification, configuration, slowed);
            assertEquals(String.valueOf(ITEMS), discarding.lastPosition("baseline-token"));
            System.out.printf("BASELINE tokenStreamedFileAgainstASlowedStore millis=%d items=%d publishes=%d%n", millis, ITEMS, publishes.get());
        }
    }

    static long run(Specification specification, Map<String, String> configuration, ContentStore contentStore) {
        long start = System.nanoTime();
        Worker.newBuilder()
                .specification(specification)
                .configuration(configuration)
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .build()
                .run();
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
    }

    // the store, with every publish taking PUBLISH_NAP_MICROS longer
    static ContentStore slowed(ContentStore contentStore, AtomicLong publishes) {
        return (ContentStore) Proxy.newProxyInstance(ContentStore.class.getClassLoader(), new Class<?>[]{ContentStore.class},
                (proxy, method, args) -> {
                    if ("publish".equals(method.getName())) {
                        publishes.incrementAndGet();
                        LockSupport.parkNanos(TimeUnit.MICROSECONDS.toNanos(PUBLISH_NAP_MICROS));
                    }
                    try {
                        return method.invoke(contentStore, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }
}
