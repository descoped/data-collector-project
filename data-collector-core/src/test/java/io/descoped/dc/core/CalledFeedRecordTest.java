package io.descoped.dc.core;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * A feed that a list calls after its items runs while the list's entries may still be running: the record of the
 * feed's first page, whose slot the read-ahead put in the stream, is kept in its place once the list's entries before
 * it are done, and the run goes on. The test makes the order certain: the list's last entry is held until the feed's
 * first page is complete, its entry done while the page after it is read ahead.
 */
@ExtendWith(TestServerExtension.class)
class CalledFeedRecordTest {

    static final String TOPIC = "called";

    // a list of two entries, each asking for its document, then a feed of two pages of one entry each
    static final String SPECIFICATION = """
            specification CALLED "a feed a list calls" {
              uses api 1, jq 1
              topic "called"

              get list "https://source.test/list" {
                items jq '.items[]' key jq '.id' {
                  store item
                  call doc(id = jq '.id')
                }
                call pages()
              }

              feed pages "https://source.test/pages?page=${page}" {
                start page = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
              }

              get doc(id) "https://source.test/doc/${id}" {
              }
            }
            """;

    @Inject
    TestServer testServer;

    static Answer source(Received request) {
        return switch (request.path()) {
            case "/list" -> Answer.json("{\"items\": [{\"id\": \"a1\"}, {\"id\": \"a2\"}]}");
            case "/pages" -> "0".equals(request.query("page"))
                    ? Answer.json("{\"items\": [{\"id\": \"b1\"}], \"next\": 1}")
                    : Answer.json("{\"items\": [{\"id\": \"b2\"}]}");
            default -> Answer.json("{\"doc\": true}");
        };
    }

    @Test
    @Timeout(120)
    void thatTheFirstPageOfAFeedIsKeptAfterTheEntriesOfTheListThatCalledIt() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(StopPinsTest.THREADS, "4");
            engineCase.settings().readAhead(2);
            engineCase.source().script(CalledFeedRecordTest::source);
            AtomicBoolean firstPageComplete = new AtomicBoolean();
            engineCase.listen(new EngineObserver() {
                @Override
                public void pageEntriesCompleted(NodeEvent feed) {
                    firstPageComplete.set(true);
                }
            });
            ScriptedSource.Hold second = engineCase.source().hold(StopPinsTest.GET, "/doc/a2");
            Run run;
            try {
                run = engineCase.start(SPECIFICATION);
                assertTrue(second.awaitArrived(20, TimeUnit.SECONDS), "a2 asks for its document");
                EngineCase.await(() -> firstPageComplete.get() || run.hasEnded(),
                        "the feed's first page is complete, or the run ended");
            } finally {
                second.release();
            }
            Ending ending = run.awaitEnd();

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("a1", "a2", "b1", "b2"), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1"), engineCase.pages(TOPIC));
        }
    }
}
