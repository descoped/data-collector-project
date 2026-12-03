package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.statusCode;
import static io.descoped.dc.api.Builders.xpath;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * retryWhile on its own (plan row 0.7): the simulated sources answer polling at once, so the golden runs do not reach
 * it. The two FREG bulk examples use it to wait for a batch that answers 404 until it is ready.
 */
@ExtendWith(TestServerExtension.class)
class RetryWhileTest {

    static final int WAIT_MILLIS = 300;

    @Inject
    TestServer testServer;

    // the mock feed answers 404 to the first two requests (retries=3: the third is served), and the rule waits after
    // each; then the page is taken as if it had answered at once
    @Test
    @Timeout(60)
    void thatAGetWaitsAndAsksAgainWhileTheStatusIsTheRulesAndThenGoesOn() throws Exception {
        SpecificationBuilder specification = Specification.start("RETRY-WHILE", "retry while", "page")
                .configure(context().topic("retry-while").header("accept", "application/xml"))
                .function(get("page")
                        .url(testServer.testURL("/api/events?position=1&pageSize=10&retries=3&test=retry-while"))
                        .retryWhile(statusCode().is(404, TimeUnit.MILLISECONDS, WAIT_MILLIS))
                        .validate(status().success(200))
                        .pipe(sequence(xpath("/feed/entry")).expected(xpath("/entry/id")))
                        .pipe(parallel(xpath("/feed/entry"))
                                .variable("position", xpath("/entry/id"))
                                .pipe(addContent("${position}", "entry"))
                                .pipe(publish("${position}"))));
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory");

        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            long start = System.nanoTime();
            Worker.newBuilder()
                    .specification(specification)
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();
            long elapsedMillis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

            assertTrue(elapsedMillis >= 2L * WAIT_MILLIS, () -> "two refusals, a wait after each: " + elapsedMillis + " ms");
            List<String> positions = StreamSnapshot.read(contentStore, "retry-while").lines()
                    .filter(line -> line.startsWith("position "))
                    .map(line -> line.substring("position ".length()))
                    .toList();
            assertEquals(IntStream.rangeClosed(1, 10).mapToObj(String::valueOf).toList(), positions);
        }
    }
}
