package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static io.descoped.dc.api.Builders.addContent;
import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.eval;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.nextPage;
import static io.descoped.dc.api.Builders.paginate;
import static io.descoped.dc.api.Builders.parallel;
import static io.descoped.dc.api.Builders.publish;
import static io.descoped.dc.api.Builders.sequence;
import static io.descoped.dc.api.Builders.status;
import static io.descoped.dc.api.Builders.whenVariableIsNull;
import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The harness of the golden runs: a specification with an absolute production host runs offline against a recorded
 * source (data.collector.http.hostMapping sends the host to the test server), and what it published is compared with a
 * golden file. Run with -Dgolden.update=true to rewrite the golden files.
 */
@ExtendWith(TestServerExtension.class)
class RecordedSourceTest {

    static final String RECORDING = "sample-items";

    @Inject
    TestServer testServer;

    static SpecificationBuilder specification() {
        return Specification.start("SAMPLE-ITEMS", "items", "loop")
                .configure(context()
                        .topic("sample-items")
                        .header("accept", "application/json")
                        .variable("nextPage", "${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}"))
                .function(paginate("loop")
                        .variable("fromPage", "${nextPage}")
                        .addPageContent("fromPage")
                        .iterate(execute("page"))
                        .prefetchThreshold(5)
                        .until(whenVariableIsNull("nextPage")))
                .function(get("page")
                        .url("https://api.example.test/api/items?page=${fromPage}&size=2")
                        .validate(status().success(200))
                        .pipe(sequence(jqpath(".items[]")).expected(jqpath(".id")))
                        .pipe(nextPage().output("nextPage", eval(jqpath(".page.number"), "currentPage", "${cast.toLong(currentPage) + 1}")))
                        .pipe(parallel(jqpath(".items[]"))
                                .variable("position", jqpath(".id"))
                                .pipe(addContent("${position}", "item"))
                                .pipe(publish("${position}")))
                        .returnVariables("nextPage"));
    }

    @Test
    void thatASpecificationRunsOfflineAgainstARecordingAndMatchesItsGoldenStream() throws Exception {
        RecordedSource.reset(RECORDING);
        Map<String, String> configuration = Map.of(
                "content.stream.connector", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.http.hostMapping", RecordedSource.hostMapping(testServer, "https://api.example.test", RECORDING));

        try (ContentStore contentStore = ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(specification())
                    .configuration(configuration)
                    .contentStore(contentStore)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();

            assertEquals(List.of(
                    "GET /api/items?page=0&size=2",
                    "GET /api/items?page=1&size=2",
                    "GET /api/items?page=2&size=2"), RecordedSource.requests(RECORDING), "the requests the source received");
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "sample-items"),
                    Path.of("src/test/resources/golden/sample-items/stream.txt"));
            StreamSnapshot.assertGolden(StreamSnapshot.read(contentStore, "sample-items-pages"),
                    Path.of("src/test/resources/golden/sample-items/pages.txt"));
        }
    }
}
