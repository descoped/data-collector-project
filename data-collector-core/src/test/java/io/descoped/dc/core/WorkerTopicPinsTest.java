package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * The topic given to the worker, written as text (EngineCase) against a source it scripts (plan row 0.5b).
 *
 * - C11 (A24): a topic given to the worker is the topic of everything the run does: the producers, the page marks a
 *   feed resumes from, and publishing.
 */
class WorkerTopicPinsTest {

    static final String ITEMS = """
            {"items": [{"id": "1001"}, {"id": "1002"}]}""";
    static final String NO_ITEMS = """
            {"items": []}""";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    static final String FROM_ZERO = "GET /c11/items?from=0";
    static final String FROM_LAST = "GET /c11/items?from=1002";
    static final List<String> BOTH = List.of("1001", "1002");

    // the items from a position: 1001 and 1002 from 0, none after 1002
    static Answer items(Received request) {
        return "/c11/items".equals(request.path())
                ? Answer.json("0".equals(request.query("from")) ? ITEMS : NO_ITEMS)
                : Answer.json(404, NOT_FOUND);
    }

    // the specification starts with a feed: its page marks are written to the worker's topic and the second run
    // resumes from them, at the next value of the last page kept, and the specification's topic stays empty. Before
    // row 1.2 (C11) the resume read the specification's topic, which stays empty, so the second run asked from 0 again
    // and published 1001 and 1002 a second time.
    @Test
    @Timeout(120)
    void thatAFeedResumesFromTheWorkersTopicAndPublishesToIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(WorkerTopicPinsTest::items);
            engineCase.settings().topic("c11-feed-worker");
            String specification = """
                    specification SHAPES "worker topic, feed" {
                      uses api 1, jq 1
                      topic "c11-feed-specification"

                      feed loop "https://source.test/c11/items?from=${fromPosition}" {
                        start fromPosition = 0
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        next fromPosition = jq '.items[-1].id'
                      }
                    }
                    """;
            assertEquals(RunStatus.COMPLETED, engineCase.run(specification).status());
            assertEquals(RunStatus.COMPLETED, engineCase.run(specification).status());

            assertEquals(List.of(FROM_ZERO, FROM_LAST, FROM_LAST), engineCase.source().lines());
            assertEquals(List.of("0"), engineCase.pages("c11-feed-worker"));
            assertEquals(BOTH, engineCase.positions("c11-feed-worker"));
            assertEquals(List.of(), engineCase.positions("c11-feed-specification"));
        }
    }
}
