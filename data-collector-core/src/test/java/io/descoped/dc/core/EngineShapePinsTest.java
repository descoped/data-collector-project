package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of engine shapes the golden runs do not reach (plan row 0.5b), on the engine as it is, defects included: a
 * later row that changes one of them changes its pin on purpose. Each test is the text of a specification
 * (EngineCase) against a source it scripts. Other shapes of the row are pinned by golden runs: a feed whose start
 * is a request, and a feed that resumes from its page mark (the golden runs of the collectors toll-tvinn and
 * moveit), a feed called from a step of a GET, stopped and resumed (Brreg's UpdatesGoldenRunTest), the JWT grant
 * (JwtGrantPinTest).
 *
 * - N2 (F15, X17): a request with "retry while" passes its rule to every request under it, so a request of a function
 *   called from its items follows the rule too. The test also shows C4 fixed: an answer that fails validation on
 *   every attempt fails the run.
 * - C9: an answer with no items is the end of the stream: the steps after the items do not run.
 * - N5 (X14): what "store" stores is decided by the path to it. In a feed, it is the item. A function with
 *   items called from an item the text cannot say (check.nested-items).
 * - C11 (A24): a topic given to the worker is the topic of everything the run does: the producers, the page marks a
 *   feed resumes from, and publishing.
 */
@ExtendWith(TestServerExtension.class)
class EngineShapePinsTest {

    static final String ITEMS = """
            {"items": [{"id": "1001"}, {"id": "1002"}]}""";
    static final String NO_ITEMS = """
            {"items": []}""";
    static final String DOC = """
            {"document": "a document"}""";
    static final String FAILED = """
            {"error": "failed"}""";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    static final String DOC_1002 = "/n2/doc/1002";
    static final String DOC_1002_REQUEST = "GET /n2/doc/1002";
    static final String FROM_ZERO = "GET /c11/items?from=0";
    static final String FROM_LAST = "GET /c11/items?from=1002";
    static final List<String> BOTH = List.of("1001", "1002");

    @Inject
    TestServer testServer;

    // the list and the documents; the document of 1002 answers 404 the first time and 500 after that
    static Answer shapes(Received request) {
        String path = request.path();
        if (DOC_1002.equals(path)) {
            return request.repeat() == 0 ? Answer.json(404, NOT_FOUND) : Answer.json(500, FAILED);
        }
        if (path.startsWith("/n2/doc/")) {
            return Answer.json(DOC);
        }
        if ("/c11/items".equals(path)) {
            return Answer.json("0".equals(request.query("from")) ? ITEMS : NO_ITEMS);
        }
        return "/n2/list".equals(path) || "/n5/list".equals(path) ? Answer.json(ITEMS) : Answer.json(404, NOT_FOUND);
    }

    EngineCase shapesCase() {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(EngineShapePinsTest::shapes);
        return engineCase;
    }

    // "list" has the rule, "doc" under it has none. The document of 1002 answers 404, then 500. The 404 is waited on
    // (50 ms) and asked again, which only the rule does (a 404 that failed validation would be one of the three
    // attempts, and the run would fail after three requests). Then 500 fails validation on each of the three attempts,
    // and the run fails at that entry with the refusal as the cause; before, the last answer was stored as the
    // document (C4).
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAGetUnderAGetWithRetryWhileFollowsTheRuleToo() throws Exception {
        try (EngineCase engineCase = shapesCase()) {
            Ending ending = engineCase.run("""
                    specification SHAPES "nested retry while" {
                      uses api 1, jq 1
                      topic "n2"

                      get list "https://source.test/n2/list" {
                        retry while 404 every 50ms
                        items jq '.items[]' key jq '.id' {
                          store entry
                          call doc(id = jq '.id')
                        }
                      }

                      get doc(id) "https://source.test/n2/doc/${id}" {
                        store doc
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status());
            List<String> chain = ending.causes();
            assertEquals(2, chain.size(), chain::toString);
            assertTrue(chain.get(0).startsWith("IllegalStateException: No response received"), chain::toString);
            assertTrue(chain.get(1).startsWith("HttpErrorException: ") && chain.get(1).contains("[500]"),
                    () -> "the last refusal is its cause, and names the status (C7): " + chain);

            List<Received> doc1002 = engineCase.source().requests().stream().filter(request -> DOC_1002.equals(request.path())).toList();
            assertEquals(List.of("GET /n2/doc/1001", DOC_1002_REQUEST, DOC_1002_REQUEST, DOC_1002_REQUEST,
                            DOC_1002_REQUEST, "GET /n2/list"), engineCase.source().lines().stream().sorted().toList(),
                    "one 404 the inherited rule waits on, then 500 on each of three attempts");
            assertTrue(Duration.between(doc1002.get(0).at(), doc1002.get(1).at()).toMillis() >= 50,
                    "the rule waits 50 ms after the 404");

            List<Message> messages = engineCase.messages("n2");
            assertEquals(List.of("1001"), messages.stream().map(Message::position).toList(),
                    "the entry before it is published, the refused one is not");
            assertEquals(DOC, messages.getFirst().text("doc"));
        }
    }

    // an answer with no items is the end of the stream: not a failure, and the steps after the items are not run on
    // the empty answer (before row 0.6 they were)
    @Test
    @Timeout(120)
    void thatAnEndOfStreamEndsTheStepsWithoutFailingTheRun() throws Exception {
        try (EngineCase engineCase = shapesCase()) {
            Ending ending = engineCase.run("""
                    specification SHAPES "end of stream" {
                      uses api 1, jq 1
                      topic "eos"

                      get empty "https://source.test/c11/items?from=1002" {
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        call after()
                      }

                      get after "https://source.test/n5/list" {
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            assertEquals(List.of(FROM_LAST), engineCase.source().lines(), "the step after the items is not run");
            assertEquals(List.of(), engineCase.positions("eos"));
        }
    }

    // a list split into entries in a feed; each entry stores its item, not the whole answer. X14: what a store stores
    // depends on the path to it
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAStoreInAFeedStoresTheItem() throws Exception {
        try (EngineCase engineCase = shapesCase()) {
            Ending ending = engineCase.run("""
                    specification SHAPES "list in a feed" {
                      uses api 1, jq 1
                      topic "n5-feed"

                      feed loop "https://source.test/n5/list?page=${fromPage}" {
                        start fromPage = 0
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        next fromPage = jq '.next'
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            assertEquals(List.of("GET /n5/list?page=0"), engineCase.source().lines());
            List<Message> messages = engineCase.messages("n5-feed");
            assertEquals(BOTH, messages.stream().map(Message::position).toList());
            assertEquals(List.of("{\"id\":\"1001\"}", "{\"id\":\"1002\"}"), messages.stream().map(message -> message.text("entry")).toList(),
                    "each entry is its item");
            assertTrue(messages.stream().allMatch(message -> message.text("manifest.json").contains("\"resource-type\":\"entry\"")),
                    () -> "the manifest names the item as the entry: " + messages.getFirst().text("manifest.json"));
        }
    }

    // the specification starts with a feed: its page marks are written to the worker's topic and the second run
    // resumes from them, at the next value of the last page kept, and the specification's topic stays empty. Before
    // row 1.2 (C11) the resume read the specification's topic, which stays empty, so the second run asked from 0 again
    // and published 1001 and 1002 a second time.
    @Test
    @Timeout(120)
    void thatAFeedResumesFromTheWorkersTopicAndPublishesToIt() throws Exception {
        try (EngineCase engineCase = shapesCase()) {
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
