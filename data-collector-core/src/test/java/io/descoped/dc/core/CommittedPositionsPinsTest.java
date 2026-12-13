package io.descoped.dc.core;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Pins of what a run does with positions that are already on its topic, on the engine as it is: what an earlier run
 * committed is never written again (#71), also when the text has no resume. When a worker starts, it reads the topic's
 * last position (the entry mark) and its page topic's last record. A list that ended skips the entries its end
 * released, wherever the source puts them now: their items do not run, and the store is told of them neither to publish
 * nor to discard. So a second run of a text without resume, over the same answer, leaves the topic as it was, and an
 * entry the source adds anywhere is written. On the open page, every entry up to and including the entry mark, in the
 * page's order, counts as committed, so an entry the source puts before the mark there is never written. The store is
 * the case's, wrapped to write down the publishes and the discards of positions the run makes, so the test shows it is
 * the worker that leaves them out, not the store. Each test is the text of a specification (EngineCase) against a
 * source it scripts.
 */
class CommittedPositionsPinsTest {

    static final String TOPIC = "committed";

    // one list with no resume: every run asks for the same list and publishes its items
    static final String SPECIFICATION = """
            specification COMMITTED "no resume" {
              uses api 1, jq 1
              topic "committed"

              get list "https://source.test/items" {
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    static Answer list(String... ids) {
        StringBuilder items = new StringBuilder();
        for (String id : ids) {
            items.append(items.isEmpty() ? "" : ", ").append("{\"id\": \"").append(id).append("\"}");
        }
        return Answer.json("{\"items\": [" + items + "]}");
    }

    // the case's store, writing down each position it is told to publish or to discard, one line each: how the
    // releases are batched is not pinned here
    static ContentStore recording(ContentStore store, List<String> calls) {
        return RunEndPinsTest.proxy(ContentStore.class, (proxy, method, args) -> {
            if (("publish".equals(method.getName()) || "discard".equals(method.getName())) && args.length == 2) {
                for (String position : (String[]) args[1]) {
                    calls.add(method.getName() + " " + args[0] + " " + position);
                }
            }
            return RunEndPinsTest.invoke(method, store, args);
        });
    }

    // a run over a list, on the case's store wrapped; the calls it made
    static List<String> run(EngineCase engineCase, String... ids) throws InterruptedException {
        AtomicReference<Answer> answer = new AtomicReference<>(list(ids));
        engineCase.source().script(request -> answer.get());
        List<String> calls = new CopyOnWriteArrayList<>();
        assertEquals(RunStatus.COMPLETED, engineCase.run(SPECIFICATION, recording(engineCase.store(), calls)).status());
        return calls;
    }

    // the second run of the same list leaves 1 and 2 out: the store is told nothing of them, and the topic holds them
    // once
    @Test
    @Timeout(60)
    void thatASecondRunOfTheSameListDiscardsWhatTheTopicHolds() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            assertEquals(List.of("publish committed 1", "publish committed 2"), sorted(run(engineCase, "1", "2")));
            assertEquals(List.of(), sorted(run(engineCase, "1", "2")));

            assertEquals(List.of("1", "2"), engineCase.positions(TOPIC));
            assertEquals(List.of("GET /items", "GET /items"), engineCase.source().lines());
        }
    }

    // a list that has grown: what follows the entry mark is new and written
    @Test
    @Timeout(60)
    void thatWhatFollowsTheEntryMarkIsWritten() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            run(engineCase, "1", "2");
            run(engineCase, "1", "2", "3");

            assertEquals(List.of("1", "2", "3"), engineCase.positions(TOPIC));
        }
    }

    // an entry the source puts before the last entry of a list that ended is written: the list skips the entries its
    // end released, wherever they are now
    @Test
    @Timeout(60)
    void thatANewEntryBeforeTheLastEntryOfAnEndedListIsWritten() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            run(engineCase, "1", "2");
            List<String> calls = run(engineCase, "0", "1", "2");

            assertEquals(List.of("publish committed 0"), sorted(calls));
            assertEquals(List.of("1", "2", "0"), engineCase.positions(TOPIC));
        }
    }

    // a list whose last entry is gone writes only what it gained, not every entry again
    @Test
    @Timeout(60)
    void thatAListWhoseLastEntryIsGoneWritesOnlyWhatItGained() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            run(engineCase, "1", "2");
            List<String> calls = run(engineCase, "1", "3");

            assertEquals(List.of("publish committed 3"), sorted(calls));
            assertEquals(List.of("1", "2", "3"), engineCase.positions(TOPIC));
        }
    }

    // on the open page, an entry the source puts before the entries a run wrote is written: the page skips only what
    // the topic holds after the feed's last record. The first run's limit cuts the feed's page after its first entry,
    // so the page is open; the next run reads it again with an entry before that one
    @Test
    @Timeout(60)
    void thatANewEntryBeforeTheWrittenEntriesOfTheOpenPageIsWritten() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            String feed = """
                    specification COMMITTED "an open page" {
                      uses api 1, jq 1
                      topic "committed"

                      feed list "https://source.test/items?page=${page}" {
                        start page = 0
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next page = jq '.next'
                      }
                    }
                    """;
            AtomicReference<Answer> answer = new AtomicReference<>(list("1", "2"));
            engineCase.source().script(request -> answer.get());
            engineCase.settings().stopAtNumberOfIterations(1);
            assertEquals(RunStatus.COMPLETED, engineCase.run(feed).status());
            assertEquals(List.of("1"), engineCase.positions(TOPIC));

            answer.set(list("0", "1", "2"));
            engineCase.settings().stopAtNumberOfIterations(null);
            assertEquals(RunStatus.COMPLETED, engineCase.run(feed).status());

            assertEquals(List.of("1", "0", "2"), engineCase.positions(TOPIC));
        }
    }

    // the entry limit counts the entries a run writes, as the user guide says: a list that an earlier run left at the
    // limit goes on in the next run under the same limit. The entries the earlier run wrote are skipped, and count
    // nothing, so each run writes its three more
    @Test
    @Timeout(60)
    void thatARunUnderTheSameLimitGoesOnWhereTheLimitedRunBefore() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> list("1", "2", "3", "4", "5", "6", "7"));
            engineCase.settings().stopAtNumberOfIterations(3);

            assertEquals(RunStatus.COMPLETED, engineCase.run(SPECIFICATION).status());
            assertEquals(List.of("1", "2", "3"), engineCase.positions(TOPIC));
            assertEquals(RunStatus.COMPLETED, engineCase.run(SPECIFICATION).status());
            assertEquals(List.of("1", "2", "3", "4", "5", "6"), engineCase.positions(TOPIC));
        }
    }

    // the publishes and discards, sorted: the entries of a list run on the pool, in any order
    static List<String> sorted(List<String> calls) {
        return calls.stream().sorted().toList();
    }
}
