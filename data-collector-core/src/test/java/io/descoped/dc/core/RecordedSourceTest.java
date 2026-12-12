package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.RecordedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * The harness of the golden runs: a specification with an absolute production host runs offline against a recorded
 * source (the kit's RecordedSource, which the case serves for the host), and what it published is compared with a
 * golden file. The specification is text, run on EngineCase with the recording beside the scripted source. Run
 * with -Dgolden.update=true to rewrite the golden files.
 */
class RecordedSourceTest {

    static final String RECORDING = "sample-items";

    final RecordedSource recording = recording();

    // the specification of the recording: its pages of two items, each item stored at its id, the pages kept. The
    // blank: the query that splits a page into its items
    static final String SPECIFICATION = """
            specification SAMPLE-ITEMS "items" {
              uses api 1, jq 1, xpath 1, regex 1
              topic "sample-items"
              source "https://api.example.test" {
                header accept = "application/json"
              }

              feed loop "https://api.example.test/api/items?page=${fromPage}&size=2" {
                accept 200
                start fromPage = 0
                items %s key jq '.id' {
                  store item
                }
                next fromPage = jq '.page.number' + 1
              }
            }
            """;

    static String text() {
        return text("jq '.items[]'");
    }

    // the specification with another query that splits a page into its items
    static String text(String items) {
        return SPECIFICATION.formatted(items);
    }

    // the recording, which answers for api.example.test
    static RecordedSource recording() {
        return RecordedSource.of(Recordings.FOLDER.resolve(RECORDING), "https://api.example.test");
    }

    // a case whose requests to api.example.test go to the recording, from its first answers
    static EngineCase recordedCase(RecordedSource recording) {
        recording.reset();
        EngineCase engineCase = EngineCase.of();
        engineCase.serve(recording);
        return engineCase;
    }

    @Test
    @Timeout(120)
    void thatASpecificationRunsOfflineAgainstARecordingAndMatchesItsGoldenStream() throws Exception {
        try (EngineCase engineCase = recordedCase(recording)) {
            assertEquals(RunStatus.COMPLETED, engineCase.run(text()).status());

            assertEquals(List.of(
                    "GET /api/items?page=0&size=2",
                    "GET /api/items?page=1&size=2",
                    "GET /api/items?page=2&size=2"), recording.requests(), "the requests the source received");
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
        String target = "/api/items?page=0&size=2";
        ScriptedSource.Hold hold = recording.hold("GET", target);
        try (SourceHost host = SourceHost.start().serve(RECORDING, recording);
             HttpClient client = HttpClient.newHttpClient()) {
            CompletableFuture<HttpResponse<String>> answer = client.sendAsync(
                    HttpRequest.newBuilder(URI.create(host.url(RECORDING) + target)).build(),
                    HttpResponse.BodyHandlers.ofString());
            try {
                assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "the request has arrived");
                assertEquals(List.of("GET " + target), recording.requests(), "and is listed while it is held");
                assertThrows(TimeoutException.class, () -> answer.get(300, TimeUnit.MILLISECONDS), "no answer while it is held");
            } finally {
                hold.release();
            }
            assertEquals(200, answer.get(20, TimeUnit.SECONDS).statusCode());
        }
    }
}
