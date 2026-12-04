package io.descoped.dc.core;

import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.stream.StreamSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * The harness of the golden runs: a specification with an absolute production host runs offline against a recorded
 * source (data.collector.http.hostMapping sends the host to the test server), and what it published is compared with a
 * golden file. The specification is text, run on EngineCase with the recording in place of the scripted source. Run
 * with -Dgolden.update=true to rewrite the golden files.
 */
@ExtendWith(TestServerExtension.class)
class RecordedSourceTest {

    static final String RECORDING = "sample-items";

    @Inject
    TestServer testServer;

    // the specification of the recording: its pages of two items, each item stored at its id, the pages kept. The
    // blanks: an entry limit and the query that splits a page into its items
    static final String SPECIFICATION = """
            specification SAMPLE-ITEMS "items" {
              topic "sample-items"
              %s
              header accept = "application/json"

              var nextPage = ${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}

              paginate loop {
                cursor fromPage = nextPage
                until nextPage is null
                read-ahead 5
                keep-pages
                call page()
              }

              get page "https://api.example.test/api/items?page=${fromPage}&size=2" {
                accept 200
                items %s key jq '.id' {
                  store item
                }
                next nextPage = jq '.page.number' as currentPage | ${cast.toLong(currentPage) + 1}
              }
            }
            """;

    static String text() {
        return text("jq '.items[]'");
    }

    // the specification with another query that splits a page into its items
    static String text(String items) {
        return SPECIFICATION.formatted("", items);
    }

    // the specification with an entry limit
    static String text(int limit) {
        return SPECIFICATION.formatted("limit " + limit + " entries", "jq '.items[]'");
    }

    // the same specification built with today's node builders, used by WorkerHealthPinTest and WorkerHealthEventsTest
    // until they are written as text; it goes with today's engine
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

    // a case whose requests to api.example.test go to the recording
    static EngineCase recordedCase(TestServer testServer) {
        RecordedSource.reset(RECORDING);
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.settings().configure("data.collector.http.hostMapping",
                RecordedSource.hostMapping(testServer, "https://api.example.test", RECORDING));
        return engineCase;
    }

    @Test
    @Timeout(120)
    void thatASpecificationRunsOfflineAgainstARecordingAndMatchesItsGoldenStream() throws Exception {
        try (EngineCase engineCase = recordedCase(testServer)) {
            assertEquals(EngineCase.Status.COMPLETED, engineCase.run(text()).status());

            assertEquals(List.of(
                    "GET /api/items?page=0&size=2",
                    "GET /api/items?page=1&size=2",
                    "GET /api/items?page=2&size=2"), RecordedSource.requests(RECORDING), "the requests the source received");
            StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), "sample-items"),
                    Path.of("src/test/resources/golden/sample-items/stream.txt"));
            StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), "sample-items-pages"),
                    Path.of("src/test/resources/golden/sample-items/pages.txt"));
        }
    }

    // a held request line is listed when its request arrives, and answered when the test releases it
    @Test
    @Timeout(60)
    void thatAHeldRequestIsAnsweredWhenItIsReleased() throws Exception {
        RecordedSource.reset(RECORDING);
        String target = "/api/items?page=0&size=2";
        RecordedSource.hold(RECORDING, "GET", target);
        try (HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> answer = client.sendAsync(
                    HttpRequest.newBuilder(URI.create(RecordedSource.baseURL(testServer, RECORDING) + target)).build(),
                    HttpResponse.BodyHandlers.ofString());
            try {
                assertTrue(RecordedSource.awaitHeld(RECORDING, 20, TimeUnit.SECONDS), "the request has arrived");
                assertEquals(List.of("GET " + target), RecordedSource.requests(RECORDING), "and is listed while it is held");
                assertThrows(TimeoutException.class, () -> answer.get(300, TimeUnit.MILLISECONDS), "no answer while it is held");
            } finally {
                RecordedSource.release(RECORDING);
            }
            assertEquals(200, answer.get(20, TimeUnit.SECONDS).statusCode());
        }
    }
}
