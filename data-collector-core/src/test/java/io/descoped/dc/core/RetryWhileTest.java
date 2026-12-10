package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * "retry while" on its own (plan row 0.7, F14): the simulated sources answer polling at once, so the golden runs do
 * not reach it. The two FREG bulk examples use it to wait for a batch that answers 404 until it is ready. The test is
 * the text of a specification (EngineCase) against a source it scripts.
 */
@ExtendWith(TestServerExtension.class)
class RetryWhileTest {

    static final int WAIT_MILLIS = 300;
    static final String PAGE = "GET /events?position=1&pageSize=10";
    // a feed of ten entries, 1 to 10
    static final String FEED = IntStream.rangeClosed(1, 10)
            .mapToObj(id -> "<entry><id>" + id + "</id></entry>")
            .collect(Collectors.joining("", "<feed>", "</feed>"));

    @Inject
    TestServer testServer;

    // the feed answers 404 to the first two requests and the feed to the third; the rule waits after each 404, then
    // the page is taken as if it had answered at once
    static Answer feed(Received request) {
        return request.repeat() < 2 ? Answer.text(404, "not ready") : Answer.xml(FEED);
    }

    @Test
    @Timeout(120)
    void thatAGetWaitsAndAsksAgainWhileTheStatusIsTheRulesAndThenGoesOn() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(RetryWhileTest::feed);
            assertEquals(WorkerStatus.COMPLETED, engineCase.run("""
                    specification RETRY-WHILE "retry while" {
                      uses api 1, xpath 1
                      topic "retry-while"
                      source "https://source.test" {
                        header accept = "application/xml"
                      }

                      get page "https://source.test/events?position=1&pageSize=10" {
                        retry while 404 every 300ms
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry
                        }
                      }
                    }
                    """).status());

            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of(PAGE, PAGE, PAGE), requests.stream().map(Received::line).toList(), "two refusals, then the feed");
            for (int i = 1; i < requests.size(); i++) {
                long waited = Duration.between(requests.get(i - 1).at(), requests.get(i).at()).toMillis();
                assertTrue(waited >= WAIT_MILLIS, "a wait of 300 ms after each refusal: " + waited + " ms");
            }
            assertEquals(IntStream.rangeClosed(1, 10).mapToObj(String::valueOf).toList(), engineCase.positions("retry-while"));
        }
    }
}
