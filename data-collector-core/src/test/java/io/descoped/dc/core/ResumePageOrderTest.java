package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.core.EngineCase.Ending;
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
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The order of a page's mark and the entries of the page after it: a page's mark is kept before any entry of a later
 * page is published, so a stop never leaves the stream more than one page past its last mark, and a resume, which
 * commits the entries up to the topic's last position in the first page it reads, writes no entry twice. The test
 * makes the order certain: the entries of the next page are done before the last entry of the page before them, the
 * run is stopped at the publish that holds the first of them, and the run is then resumed.
 */
@ExtendWith(TestServerExtension.class)
class ResumePageOrderTest {

    static final String TOPIC = "order";
    static final String DOC_4 = "/doc/4";
    static final String DOC_6 = "GET /doc/6";

    // pages of two items, each of which asks for its document; page 3 has no items, which ends the stream
    static final String SPECIFICATION = """
            specification ORDER "pages in order" {
              uses api 1, jq 1
              topic "order"

              feed loop "https://source.test/items?page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                  call doc(id = jq '.id')
                }
                next page = jq '.next'
              }

              get doc(id) "https://source.test/doc/${id}" {
              }
            }
            """;

    @Inject
    TestServer testServer;

    // page p has the items 2p + 1 and 2p + 2 and the next page, up to page 3, which has none
    static Answer source(Received request) {
        if (!"/items".equals(request.path())) {
            return Answer.json("{\"doc\": true}");
        }
        int page = Integer.parseInt(request.query("page"));
        if (page >= 3) {
            return Answer.json("{\"items\": []}");
        }
        return Answer.json("{\"items\": [{\"id\": \"%d\"}, {\"id\": \"%d\"}], \"next\": %d}"
                .formatted(2 * page + 1, 2 * page + 2, page + 1));
    }

    // the store, but that the publish that holds the position stops the run first, then publishes
    static ContentStore stoppingAt(ContentStore store, String position, AtomicReference<EngineCase.Run> run) {
        return RunEndPinsTest.proxy(ContentStore.class, (proxy, method, args) -> {
            if ("publish".equals(method.getName()) && TOPIC.equals(args[0])
                    && Arrays.asList((String[]) args[1]).contains(position)) {
                run.get().stop();
            }
            return RunEndPinsTest.invoke(method, store, args);
        });
    }

    // Two places: item 6 of page 2 starts only when item 5 is done and gave its place back, while 4, the last item of
    // page 1, is held. So when 4 is released, 5 is done before it, and the run is stopped at the publish of 5. The
    // mark of page 1 is kept before 5 is published, and the resume starts at page 2, where 5 (and 6, when it was
    // published) is committed: every entry once, in order
    @Test
    @Timeout(120)
    void thatAResumeAfterAStopAtTheFirstEntryOfAPageWritesNoEntryTwice() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(StopPinsTest.THREADS, "2");
            engineCase.settings().readAhead(10);
            engineCase.source().script(ResumePageOrderTest::source);
            ScriptedSource.Hold fourth = engineCase.source().hold(StopPinsTest.GET, DOC_4);
            AtomicReference<EngineCase.Run> run = new AtomicReference<>();
            Ending stopped;
            try {
                run.set(engineCase.start(SPECIFICATION, stoppingAt(engineCase.store(), "5", run)));
                assertTrue(fourth.awaitArrived(20, TimeUnit.SECONDS), "4 asks for its document");
                EngineCase.await(() -> engineCase.source().lines().contains(DOC_6), "6 asks for its document");
            } finally {
                fourth.release();
            }
            stopped = run.get().awaitEnd();
            assertEquals(Status.CANCELED, stopped.status(), stopped.causes()::toString);

            Ending resumed = engineCase.run(SPECIFICATION);

            assertEquals(Status.COMPLETED, resumed.status(), resumed.causes()::toString);
            assertEquals(List.of("1", "2", "3", "4", "5", "6"), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1", "2"), engineCase.pages(TOPIC));
        }
    }
}
