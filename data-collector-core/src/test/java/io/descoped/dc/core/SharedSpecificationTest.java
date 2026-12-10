package io.descoped.dc.core;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.SpecificationDump;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.recorded.RecordedSource;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import io.descoped.dc.testkit.Run;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * A specification is immutable data (plan row 1.2): one model of a text runs twice in a row, and in two workers at
 * once, also with a query bound to a variable each worker gives, each run gives the whole stream of the golden run of
 * RecordedSourceTest, and the model's dump is the same after the runs as before. And the worker refuses what would
 * make a run fail: a call of a function the specification does not have, and functions that call each other in a
 * cycle. The runs are on EngineCase, against the recording of RecordedSourceTest.
 */
@ExtendWith(TestServerExtension.class)
class SharedSpecificationTest {

    static final String GOLDEN_TOPIC = "sample-items";
    static final String FIRST_PAGE = "GET /api/items?page=0&size=2";
    static final List<String> REQUESTS = List.of(FIRST_PAGE, "GET /api/items?page=1&size=2", "GET /api/items?page=2&size=2");

    @Inject
    TestServer testServer;

    // what a run published to its topic and page topic is what the golden run published to sample-items: the topic
    // name in the manifests is the only difference
    static void assertGoldenStream(EngineCase engineCase, String topic) throws InterruptedException, IOException {
        assertEquals(Files.readString(Path.of("src/test/resources/golden/sample-items/stream.txt")),
                StreamSnapshot.read(engineCase.store(), topic).replace(topic, GOLDEN_TOPIC), topic);
        assertEquals(Files.readString(Path.of("src/test/resources/golden/sample-items/pages.txt")),
                StreamSnapshot.read(engineCase.store(), topic + "-pages").replace(topic, GOLDEN_TOPIC), topic + "-pages");
    }

    @Test
    @Timeout(120)
    void thatOneSpecificationRunsTwiceInARowAndGivesTheSameStream() throws Exception {
        Specification specification = EngineCase.read(RecordedSourceTest.text());
        String dump = SpecificationDump.dump(specification);

        for (String topic : List.of("shared-first", "shared-second")) {
            try (EngineCase engineCase = RecordedSourceTest.recordedCase(testServer)) {
                engineCase.settings().topic(topic);
                assertEquals(WorkerStatus.COMPLETED, engineCase.start(specification).awaitEnd().status());

                assertEquals(REQUESTS, RecordedSource.requests(RecordedSourceTest.RECORDING), topic);
                assertGoldenStream(engineCase, topic);
            }
        }

        assertEquals(dump, SpecificationDump.dump(specification), "the runs wrote nothing into the specification");
    }

    // the first page is held until both workers have asked for it, so both runs are in flight at once
    @Test
    @Timeout(120)
    void thatTwoWorkersRunAtOnceFromOneSpecificationAndBothGiveTheWholeStream() throws Exception {
        Specification specification = EngineCase.read(RecordedSourceTest.text());
        String dump = SpecificationDump.dump(specification);

        try (EngineCase engineCase = RecordedSourceTest.recordedCase(testServer)) {
            runAtOnce(engineCase, () -> engineCase.start(specification), "shared-one", "shared-two");
            assertGoldenStream(engineCase, "shared-one");
            assertGoldenStream(engineCase, "shared-two");
        }

        assertEquals(dump, SpecificationDump.dump(specification), "the runs wrote nothing into the specification");
    }

    // the items of a page are split by a query that binds a parameter each worker is given another value of; each run
    // reads its own value from the one compiled query, and both keep every item
    @Test
    @Timeout(120)
    void thatTwoWorkersEvaluateABoundQueryAtOnce() throws Exception {
        Specification specification = EngineCase.read(RecordedSourceTest.text(
                "jq '.items[] | select(.name != $skipped)' with { skipped = skippedName }")
                .replace("  topic \"sample-items\"\n", "  topic \"sample-items\"\n  parameter skippedName = \"\"\n"));

        try (EngineCase engineCase = RecordedSourceTest.recordedCase(testServer)) {
            Iterator<Object> values = List.<Object>of("none", "nobody").iterator();
            runAtOnce(engineCase, () -> {
                engineCase.settings().parameter("skippedName", values.next());
                return engineCase.start(specification);
            }, "bound-text", "bound-number");
            assertGoldenStream(engineCase, "bound-text");
            assertGoldenStream(engineCase, "bound-number");
        }
    }

    // a run started for a topic
    interface Starter {
        Run start();
    }

    // runs two workers at once, one for each topic: the held first page is released when both have asked for it; each
    // asks for each page once
    static void runAtOnce(EngineCase engineCase, Starter starter, String firstTopic, String secondTopic) throws Exception {
        RecordedSource.hold(RecordedSourceTest.RECORDING, "GET", "/api/items?page=0&size=2");
        Run first;
        Run second;
        try {
            engineCase.settings().topic(firstTopic);
            first = starter.start();
            engineCase.settings().topic(secondTopic);
            second = starter.start();
            EngineCase.await(() -> Collections.frequency(RecordedSource.requests(RecordedSourceTest.RECORDING), FIRST_PAGE) == 2,
                    "both workers ask for the first page");
            assertFalse(first.hasEnded() || second.hasEnded(), "no run ends before both have asked");
        } finally {
            RecordedSource.release(RecordedSourceTest.RECORDING);
        }
        assertEquals(WorkerStatus.COMPLETED, first.awaitEnd().status());
        assertEquals(WorkerStatus.COMPLETED, second.awaitEnd().status());

        List<String> requests = RecordedSource.requests(RecordedSourceTest.RECORDING);
        for (String request : REQUESTS) {
            assertEquals(2, Collections.frequency(requests, request), () -> "each worker asks once: " + requests);
        }
    }

    // the refusal of the worker for a text
    static PlanException refusal(EngineCase engineCase, String text) {
        return assertThrows(PlanException.class, () -> engineCase.start(text));
    }

    @Test
    @Timeout(120)
    void thatACallOfAnUnknownFunctionIsRefused() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            PlanException refusal = refusal(engineCase, """
                    specification UNKNOWN "an unknown function" {
                      uses api 1
                      topic "unknown"

                      get list "https://source.test/list" {
                        call missing()
                      }
                    }
                    """);

            assertEquals(List.of("check.unknown-function list#0 (target)"), refusal.diagnostics().stream()
                    .map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " (" + diagnostic.field() + ")")
                    .toList());
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    // a cycle under an each too, whose children the traversal of the nodes did not see (A4)
    @Test
    @Timeout(120)
    void thatFunctionsThatCallEachOtherInACycleAreRefused() {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            PlanException cycle = refusal(engineCase, """
                    specification CYCLE "a cycle" {
                      uses api 1, jq 1
                      topic "cycle"
                      parameter first = "1"

                      get start "https://source.test/start" {
                        call loop()
                      }

                      feed loop "https://source.test/page?position=${position}" {
                        start position = "${first}"
                        each jq '.items[]' {
                          call loop()
                        }
                        next position = jq '.next'
                      }
                    }
                    """);
            assertEquals(List.of("The functions call each other in a cycle: loop -> loop"), messages(cycle));

            PlanException itself = refusal(engineCase, """
                    specification ITSELF "a function that calls itself" {
                      uses api 1
                      topic "itself"

                      get self "https://source.test/self" {
                        call self()
                      }
                    }
                    """);
            assertEquals(List.of("The functions call each other in a cycle: self -> self"), messages(itself));
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    static List<String> messages(PlanException refusal) {
        return refusal.diagnostics().stream().map(Diagnostic::message).toList();
    }
}
