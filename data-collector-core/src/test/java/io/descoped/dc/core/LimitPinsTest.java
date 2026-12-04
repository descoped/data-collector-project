package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import javax.inject.Inject;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of the limits a run holds and what crossing one gives (inventory group J): the longest position the store
 * takes, the content a run holds while an earlier position is not done (J4), and the wait of
 * data.collector.parallel.queueBuffer.threshold (J2). The entry limit (`limit n entries`, E14) is pinned with the
 * stream's tests.
 */
@ExtendWith(TestServerExtension.class)
class LimitPinsTest {

    static final String TOPIC = "limits";
    static final String GET = "GET";
    static final String ITEM = "item";

    // a GET of a page; each item asks for its document by its number on the page, then is stored at its id
    static final String SPECIFICATION = """
            specification limits "limits" {
              topic "limits"

              get list "https://source.test/items" {
                items jq '.items[]' key jq '.id' {
                  call doc(n = jq '.n')
                  store item
                }
              }

              get doc "https://source.test/doc/${n}" {
              }
            }
            """;

    @Inject
    TestServer testServer;

    // a page of items with the ids, each with its number on the page from 1
    static String page(String... ids) {
        StringBuilder page = new StringBuilder("{\"items\": [");
        for (int i = 0; i < ids.length; i++) {
            page.append(i == 0 ? "" : ", ").append("{\"id\": \"").append(ids[i]).append("\", \"n\": \"").append(i + 1).append("\"}");
        }
        return page.append("]}").toString();
    }

    EngineCase pageCase(String... ids) {
        EngineCase engineCase = EngineCase.of(testServer);
        engineCase.source().script(request -> "/items".equals(request.path()) ? Answer.json(page(ids)) : Answer.json("{}"));
        return engineCase;
    }

    static String repeat(String text, int times) {
        return text.repeat(times);
    }

    // a position is at most 2000 bytes in UTF-8 (rawdata.limits.max-position-bytes): a longer one is refused when it
    // is published, which fails the run; nothing after it is published. The second item's document is held until the
    // first is published, so that the first is published on its own: positions published together with the long one
    // would be refused with it. The failure is the refusal, or a later item's "Nothing more is released" with the
    // refusal as its cause
    @ParameterizedTest
    @CsvSource({"k, 2000, 0", "k, 2001, 2001", "æ, 1001, 2002"})
    @Timeout(60)
    void thatAPositionLongerThan2000BytesFailsTheRun(String character, int times, int bytes) throws Exception {
        String longKey = repeat(character, times);
        try (EngineCase engineCase = pageCase("1", longKey, "3")) {
            // four threads: the first item is published while the second's document is held on another
            engineCase.settings().configure("data.collector.worker.threads", "4");
            ScriptedSource.Hold hold = engineCase.source().hold(GET, "/doc/2");
            EngineCase.Run run = engineCase.start(SPECIFICATION);
            try {
                EngineCase.await(() -> "1".equals(engineCase.store().lastPosition(TOPIC)), "the first item is published");
            } finally {
                hold.release();
            }
            Ending ending = run.awaitEnd();

            if (bytes == 0) {
                assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
                assertEquals(List.of("1", longKey, "3"), engineCase.positions(TOPIC));
            } else {
                assertEquals(Status.FAILED, ending.status());
                List<String> causes = ending.causes();
                assertEquals("IllegalArgumentException: A position is at most 2000 bytes in UTF-8 ('rawdata.limits.max-position-bytes'): " + bytes,
                        causes.getLast());
                // the refusal is the failure, or the cause of a later item's, whichever thread the run hears from first
                assertTrue(causes.size() == 1 || causes.equals(List.of(
                        "IllegalStateException: Nothing more is released: an earlier release failed", causes.getLast())), causes::toString);
                assertEquals(List.of("1"), engineCase.positions(TOPIC));
            }
        }
    }

    // J4: while the first item's document is held, the items after it are done and their content is held in the
    // store, buffered and not published; once the first is answered, all are published and nothing stays buffered
    @Test
    @Timeout(60)
    void thatTheContentOfLaterItemsIsHeldWhileAnEarlierItemIsNotDone() throws Exception {
        try (EngineCase engineCase = pageCase("1", "2", "3", "4", "5")) {
            // four threads: items 2 to 5 run beside the first, whose document is held
            engineCase.settings().configure("data.collector.worker.threads", "4");
            ScriptedSource.Hold hold = engineCase.source().hold(GET, "/doc/1");
            EngineCase.Run run = engineCase.start(SPECIFICATION);
            try {
                EngineCase.await(() -> IntStream.rangeClosed(2, 5).allMatch(item -> !engineCase.store().contentKeys(TOPIC, String.valueOf(item)).isEmpty()),
                        "items 2 to 5 are buffered");
                assertEquals(Set.of(ITEM), engineCase.store().contentKeys(TOPIC, "5"));
                assertEquals(Set.of(), engineCase.store().contentKeys(TOPIC, "1"), "the first item has not stored");
                assertEquals(List.of(), engineCase.positions(TOPIC), "nothing is published while the first item is not done");
            } finally {
                hold.release();
            }

            assertEquals(Status.COMPLETED, run.awaitEnd().status());
            assertEquals(List.of("1", "2", "3", "4", "5"), engineCase.positions(TOPIC));
            assertTrue(IntStream.rangeClosed(1, 5).allMatch(item -> engineCase.store().contentKeys(TOPIC, String.valueOf(item)).isEmpty()),
                    "nothing stays buffered");
        }
    }

    // J2, W10: with data.collector.parallel.queueBuffer.threshold n, the page waits for every n items before it starts
    // more: with the threshold 2 and the first document held, the second item is asked for and the third is not
    @Test
    @Timeout(60)
    void thatTheQueueBufferThresholdMakesThePageWaitForEachThresholdOfItems() throws Exception {
        try (EngineCase engineCase = pageCase("1", "2", "3", "4", "5")) {
            // four threads: more than the threshold, so only the threshold holds the third item back
            engineCase.settings().configure("data.collector.worker.threads", "4");
            engineCase.settings().configure("data.collector.parallel.queueBuffer.threshold", "2");
            ScriptedSource.Hold hold = engineCase.source().hold(GET, "/doc/1");
            EngineCase.Run run = engineCase.start(SPECIFICATION);
            try {
                EngineCase.await(() -> engineCase.source().lines().contains("GET /doc/2"), "the second item is asked for");
                // a window in which the third would be asked for if nothing held it back
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(500));
                assertFalse(engineCase.source().lines().contains("GET /doc/3"), "the third waits for the first two");
            } finally {
                hold.release();
            }

            assertEquals(Status.COMPLETED, run.awaitEnd().status());
            assertEquals(6, engineCase.source().lines().size());
            assertEquals(List.of("1", "2", "3", "4", "5"), engineCase.positions(TOPIC));
        }
    }
}
