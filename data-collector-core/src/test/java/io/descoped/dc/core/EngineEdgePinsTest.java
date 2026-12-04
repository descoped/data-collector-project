package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what the stream judges do not look at, on the engine as it is, defects included: a later change of any of
 * them changes its pin on purpose. Each test is the text of a specification (EngineCase) against a source it scripts,
 * and looks only at what comes out: the requests the source got, the topic and its page topic, how the run ended and
 * the failure the caller gets. The source holds a request where a test needs an order; a test waits for a state it
 * can see, never for a time.
 *
 * - A failure in the middle of a page: one entry is refused while the entries around it run.
 * - A stop while the engine waits: a stop, as the server stops a task, while the source holds the first page, the
 *   read-ahead page, or the request of an entry. A stop while the engine waits for a read-ahead nobody asks for
 *   (no read-ahead) is pinned in DefectPinsTest (C3, C6).
 * - Shapes no example has: the same position twice in one page, and a next after the items. The shapes the text
 *   cannot say (a Sequence after a Parallel, a paginate with two targets, two sequences in a function, a NextPage
 *   after the Parallel) are pinned on the old engine in OldEngineOnlyPinsTest. A Publish of a position that has no
 *   content is pinned in DefectPinsTest (C5).
 */
@ExtendWith(TestServerExtension.class)
class EngineEdgePinsTest {

    static final String TOPIC = "edges";
    static final String PAGES_TOPIC = TOPIC + "-pages";
    static final String GET = "GET";
    static final String FIRST = "1001";
    static final String SECOND = "1002";
    static final String DOC_1001 = "GET /doc/1001";
    static final String DOC_1002_TARGET = "/doc/1002";
    static final String DOC_1002 = GET + " " + DOC_1002_TARGET;
    static final String DOC_1003 = "GET /doc/1003";
    static final String SECOND_PAGE = "/items?page=1";
    static final String SECOND_PAGE_REQUEST = GET + " " + SECOND_PAGE;
    static final String FIRST_PAGE = "/items?page=0";
    static final String FIRST_PAGE_REQUEST = GET + " " + FIRST_PAGE;
    static final List<String> EVERY_POSITION = List.of(FIRST, SECOND, "1003", "1004");
    static final List<String> EVERY_PAGE = List.of("0", "1");
    static final String DOC = """
            {"doc": true}""";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    static final List<String> PAGES = List.of("""
            {"page": {"number": 0}, "items": [{"id": "1001"}, {"id": "1002"}, {"id": "1003"}]}""", """
            {"page": {"number": 1}, "items": [{"id": "1004"}]}""", """
            {"page": {"number": 2}, "items": []}""");

    // pages of 3, 1 and 0 entries; each entry asks for its document, then stores its item. A run resumes at the
    // page after the last complete page, and reads ahead only once every entry of the page is published (read-ahead
    // 1). The next step is written before the items, or after them.
    static final String SPECIFICATION = """
            specification EDGES "pages" {
              topic "edges"
              var nextPage = ${cast.toLong(contentStream.lastOrInitialPagePosition(-1)) + 1}

              paginate loop {
                cursor fromPage = nextPage
                until nextPage is null
                read-ahead 1
                keep-pages
                call page()
              }

              get page "https://source.test/items?page=${fromPage}" {
                %s
                items jq '.items[]' key jq '.id' {
                  call doc(id = jq '.id')
                  store item
                }
                %s
              }

              get doc "https://source.test/doc/${id}" {
              }
            }
            """;
    static final String NEXT = "next nextPage = jq '.page.number' as currentPage | ${cast.toLong(currentPage) + 1}";
    static final String NEXT_BEFORE_THE_ITEMS = SPECIFICATION.formatted(NEXT, "");

    @Inject
    TestServer testServer;

    // the pages and the documents; the document of 1002 is refused (404) the first given number of times
    static Answer pages(Received request, int refusals) {
        String path = request.path();
        if ("/items".equals(path)) {
            return Answer.json(PAGES.get(Integer.parseInt(request.query("page"))));
        }
        if (DOC_1002_TARGET.equals(path) && request.repeat() < refusals) {
            return Answer.json(404, NOT_FOUND);
        }
        return path.startsWith("/doc/") ? Answer.json(DOC) : Answer.json(404, NOT_FOUND);
    }

    EngineCase pagesCase(int refusals) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(request -> pages(request, refusals));
        return engineCase;
    }

    // the requests from the n-th on, sorted: entries ask in any order
    static List<String> requestsFrom(EngineCase engineCase, int first) {
        List<String> requests = engineCase.source().lines();
        return requests.subList(first, requests.size()).stream().sorted().toList();
    }

    static boolean requested(EngineCase engineCase, String target) {
        return engineCase.source().lines().contains(GET + " " + target);
    }

    // the requests of a run of the pages from page 0 to the end, sorted
    static final List<String> WHOLE_RUN = List.of(
            DOC_1001, DOC_1002, DOC_1003, "GET /doc/1004",
            FIRST_PAGE_REQUEST, SECOND_PAGE_REQUEST, "GET /items?page=2");

    // ---- a failure in the middle of a page ----

    // the document of 1002 is refused on each of the three attempts (404). The source holds its first attempt until
    // 1001 is published and 1003 has asked for its document: 1001 stays in the stream, 1003 is fetched and not
    // published, the page is not committed and the run fails with the refusal, wrapped. The resume fetches the page
    // again from its first entry: 1001 is fetched again and not written again, 1002 (now answered) and 1003 follow.
    @Test
    @Timeout(120)
    void thatARefusedEntryInTheMiddleOfAPageFailsTheRunAndTheResumeFetchesTheWholePageAgain() throws Exception {
        try (EngineCase engineCase = pagesCase(3)) {
            ScriptedSource.Hold hold = engineCase.source().hold(GET, DOC_1002_TARGET);
            EngineCase.Run run = engineCase.start(NEXT_BEFORE_THE_ITEMS);
            try {
                assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "1002 asks for its document");
                EngineCase.await(() -> FIRST.equals(engineCase.store().lastPosition(TOPIC)) && requested(engineCase, "/doc/1003"),
                        "1001 is published and 1003 has asked for its document");
            } finally {
                hold.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(Status.FAILED, ending.status());
            List<String> chain = ending.causes();
            assertEquals(3, chain.size(), chain::toString);
            assertTrue(chain.get(0).startsWith("CompletionException: java.lang.IllegalStateException: No response received"), chain::toString);
            assertTrue(chain.get(1).startsWith("IllegalStateException: No response received"), chain::toString);
            assertTrue(chain.get(2).startsWith("HttpErrorException: ") && chain.get(2).contains("[404]"), () -> "with the last refusal as its cause: " + chain);
            int failed = engineCase.source().lines().size();
            assertEquals(List.of(DOC_1001, DOC_1002, DOC_1002, DOC_1002, DOC_1003, FIRST_PAGE_REQUEST),
                    requestsFrom(engineCase, 0), "no read-ahead: the page never completed");
            assertEquals(List.of(FIRST), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.positions(PAGES_TOPIC), "the failed page is not committed");

            assertEquals(Status.COMPLETED, engineCase.run(NEXT_BEFORE_THE_ITEMS).status());
            assertEquals(WHOLE_RUN, requestsFrom(engineCase, failed), "the resume starts at the failed page's first entry");
            assertEquals(EVERY_POSITION, engineCase.positions(TOPIC), "each position once, in order");
            assertEquals(EVERY_PAGE, engineCase.positions(PAGES_TOPIC));
        }
    }

    // ---- a stop while the engine waits ----

    // the run is stopped, as the server stops a task, while the source holds a request; the request is not aborted:
    // the run has not ended when the stop returns, and ends once the source answers. A held page is answered and its
    // entries fan out, but none of them runs a step. The run ends CANCELED, with a TerminationException as the failure
    // or as its cause (whether it is wrapped depends on which thread sees the stop first).
    static void stopWhileHeld(EngineCase engineCase, String heldTarget, BooleanSupplier readyToStop) throws InterruptedException {
        ScriptedSource.Hold hold = engineCase.source().hold(GET, heldTarget);
        EngineCase.Run run = engineCase.start(NEXT_BEFORE_THE_ITEMS);
        try {
            assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "the source holds " + heldTarget);
            EngineCase.await(readyToStop, "the run is where the test stops it");
            run.stop();
            assertFalse(run.hasEnded(), "the run does not end while the source holds its request");
        } finally {
            hold.release();
        }
        Ending ending = run.awaitEnd();
        assertEquals(Status.CANCELED, ending.status());
        assertTrue(ending.isStopped(), () -> "the run is stopped: " + ending.causes());
    }

    @Test
    @Timeout(120)
    void thatAStopWhileTheFirstPageIsInFlightPublishesNothingAndTheResumeStartsOver() throws Exception {
        try (EngineCase engineCase = pagesCase(0)) {
            stopWhileHeld(engineCase, FIRST_PAGE, () -> true);
            List<String> stopped = engineCase.source().lines();
            assertEquals(List.of(FIRST_PAGE_REQUEST), stopped, "no entry asks for its document");
            assertEquals(List.of(), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.positions(PAGES_TOPIC));

            assertEquals(Status.COMPLETED, engineCase.run(NEXT_BEFORE_THE_ITEMS).status());
            assertEquals(WHOLE_RUN, requestsFrom(engineCase, stopped.size()));
            assertEquals(EVERY_POSITION, engineCase.positions(TOPIC));
            assertEquals(EVERY_PAGE, engineCase.positions(PAGES_TOPIC));
        }
    }

    // the read-ahead of page 1 is held after page 0 is published and committed
    @Test
    @Timeout(120)
    void thatAStopWhileTheReadAheadIsInFlightKeepsTheCompletePagesAndTheResumeGoesOnAfterThem() throws Exception {
        try (EngineCase engineCase = pagesCase(0)) {
            stopWhileHeld(engineCase, SECOND_PAGE, () -> "0".equals(engineCase.store().lastPosition(PAGES_TOPIC)));
            List<String> stopped = engineCase.source().lines();
            assertEquals(List.of(DOC_1001, DOC_1002, DOC_1003, FIRST_PAGE_REQUEST, SECOND_PAGE_REQUEST),
                    requestsFrom(engineCase, 0), "1004 does not ask for its document");
            assertEquals(List.of(FIRST, SECOND, "1003"), engineCase.positions(TOPIC));
            assertEquals(List.of("0"), engineCase.positions(PAGES_TOPIC));

            assertEquals(Status.COMPLETED, engineCase.run(NEXT_BEFORE_THE_ITEMS).status());
            assertEquals(List.of("GET /doc/1004", SECOND_PAGE_REQUEST, "GET /items?page=2"),
                    requestsFrom(engineCase, stopped.size()), "the resume starts at the page after the last complete page");
            assertEquals(EVERY_POSITION, engineCase.positions(TOPIC));
            assertEquals(EVERY_PAGE, engineCase.positions(PAGES_TOPIC));
        }
    }

    // the document of 1002 is held after 1001 is published and 1003 has asked for its document
    @Test
    @Timeout(120)
    void thatAStopWhileAnEntryIsInFlightKeepsTheEntriesBeforeItAndTheResumeFetchesThePageAgain() throws Exception {
        try (EngineCase engineCase = pagesCase(0)) {
            stopWhileHeld(engineCase, DOC_1002_TARGET,
                    () -> FIRST.equals(engineCase.store().lastPosition(TOPIC)) && requested(engineCase, "/doc/1003"));
            List<String> stopped = engineCase.source().lines();
            assertEquals(List.of(DOC_1001, DOC_1002, DOC_1003, FIRST_PAGE_REQUEST),
                    requestsFrom(engineCase, 0), "no read-ahead: the page never completed");
            assertEquals(List.of(FIRST), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.positions(PAGES_TOPIC));

            assertEquals(Status.COMPLETED, engineCase.run(NEXT_BEFORE_THE_ITEMS).status());
            assertEquals(WHOLE_RUN, requestsFrom(engineCase, stopped.size()), "the resume fetches the stopped page again, 1001 too");
            assertEquals(EVERY_POSITION, engineCase.positions(TOPIC), "each position once, in order");
            assertEquals(EVERY_PAGE, engineCase.positions(PAGES_TOPIC));
        }
    }

    // ---- shapes no example has ----

    // the next step written after the items gives the same run as before them: every page, every entry once, in
    // order. The text form of OldEngineOnlyPinsTest#thatANextPageAfterTheParallelPagesAsBeforeIt: today's lowering puts
    // the NextPage before the Parallel whatever the order of the text, so on today's engine both texts run alike.
    @Test
    @Timeout(120)
    void thatANextAfterTheItemsPagesAsBeforeThem() throws Exception {
        try (EngineCase engineCase = pagesCase(0)) {
            assertEquals(Status.COMPLETED, engineCase.run(SPECIFICATION.formatted("", NEXT)).status());

            assertEquals(WHOLE_RUN, requestsFrom(engineCase, 0));
            assertEquals(EVERY_POSITION, engineCase.positions(TOPIC));
            assertEquals(EVERY_PAGE, engineCase.positions(PAGES_TOPIC));
        }
    }

    // a page lists 1001 twice (items a and c). The third entry is held until 1001 and 1002 are published; then it
    // stores and publishes 1001 again: the stream has 1001 twice, each with its own item. A defect, I believe: a
    // position is in the stream more than once.
    @Test
    @Timeout(120)
    void thatAPositionTwiceInAPageIsPublishedTwice() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> "/duplicates".equals(request.path())
                    ? Answer.json("""
                    {"items": [{"id": "1001", "name": "a"}, {"id": "1002", "name": "b"}, {"id": "1001", "name": "c"}]}""")
                    : Answer.json(DOC));
            ScriptedSource.Hold hold = engineCase.source().hold(GET, "/doc/c");
            EngineCase.Run run = engineCase.start("""
                    specification EDGES "a position twice" {
                      topic "edges"

                      get list "https://source.test/duplicates" {
                        items jq '.items[]' key jq '.id' {
                          call doc(name = jq '.name')
                          store item
                        }
                      }

                      get doc "https://source.test/doc/${name}" {
                      }
                    }
                    """);
            try {
                assertTrue(hold.awaitArrived(20, TimeUnit.SECONDS), "the third entry asks for its document");
                EngineCase.await(() -> SECOND.equals(engineCase.store().lastPosition(TOPIC)), "1001 and 1002 are published");
            } finally {
                hold.release();
            }
            assertEquals(Status.COMPLETED, run.awaitEnd().status());

            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(List.of(FIRST, SECOND, FIRST), messages.stream().map(Message::position).toList());
            assertEquals(List.of("{\"id\":\"1001\",\"name\":\"a\"}", "{\"id\":\"1002\",\"name\":\"b\"}", "{\"id\":\"1001\",\"name\":\"c\"}"),
                    messages.stream().map(message -> message.text("item")).toList(), "each 1001 holds its own item");
        }
    }
}
