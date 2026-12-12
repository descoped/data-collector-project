package io.descoped.dc.testkit;

import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The kit from an author's side: a text of two pages of events, run against the scripted source and against a
 * recording, tried as one page, interrupted and resumed.
 */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class SpecificationCaseTest {

    static final String API = "https://api.example.com";

    static final String EVENTS = """
            specification events "Collect events" {
              uses api 1, jq 1
              topic "events"

              parameter kind = "all"

              feed events "https://api.example.com/events?kind=${kind}&page=${page}" {
                start page = 1
                items jq '.entries[]' key jq '.id' {
                  store entry
                }
                next page = jq '.next'
              }
            }
            """;

    static final String FIRST = """
            {"entries": [{"id": "a"}, {"id": "b"}], "next": 2}""";
    static final String LAST = """
            {"entries": [{"id": "c"}, {"id": "d"}], "next": null}""";

    static Answer page(Received request) {
        return switch (request.query("page")) {
            case "1" -> Answer.json(FIRST);
            case "2" -> Answer.json(LAST);
            default -> Answer.text(404, "no such page");
        };
    }

    SpecificationCase events() {
        SpecificationCase events = SpecificationCase.open().scripted(API);
        events.source().script(SpecificationCaseTest::page);
        return events;
    }

    @Test
    void thatARunIsReadAsACallerSeesIt() throws InterruptedException {
        try (SpecificationCase events = events()) {
            events.run(EVENTS).assertCompleted();

            assertEquals(List.of("a", "b", "c", "d"), events.positions("events"));
            assertEquals("{\"id\":\"a\"}", events.messages("events").getFirst().text("entry"));
            assertEquals(List.of("1", "2"), events.pages("events"));
            assertEquals(List.of("GET /events?kind=all&page=1", "GET /events?kind=all&page=2"), events.source().lines());
        }
    }

    @Test
    void thatAWorkerIsGivenWhatACallerGivesIt() throws InterruptedException {
        try (SpecificationCase events = events().parameter("kind", "new").topic("other")) {
            BuiltWorker worker = events.build(EVENTS);
            assertEquals("other", worker.topic());
            events.start(worker).awaitEnd().assertCompleted();

            assertEquals(List.of("a", "b", "c", "d"), events.positions("other"));
            assertEquals("GET /events?kind=new&page=1", events.source().lines().getFirst());
        }
    }

    // a limit holds for the runs built after it, until noLimit lets them write every entry: the second run goes on
    // where the first stopped
    @Test
    void thatALimitHoldsUntilItIsLifted() throws InterruptedException {
        try (SpecificationCase events = events()) {
            events.limit(2).run(EVENTS);
            List<String> limited = events.positions("events");
            assertTrue(limited.size() < 4, () -> "the limit stops the run: " + limited);

            events.noLimit().run(EVENTS).assertCompleted();
            assertEquals(List.of("a", "b", "c", "d"), events.positions("events"));
        }
    }

    @Test
    void thatAFailureIsAssertedByItsMessage() throws InterruptedException {
        try (SpecificationCase events = events()) {
            events.source().script(request -> Answer.text(404, "gone"));

            Ending ending = events.run(EVENTS);

            ending.assertFailed("404");
            assertEquals(RunStatus.FAILED, ending.status());
            assertThrows(AssertionError.class, ending::assertCompleted);
            assertEquals(List.of(), events.positions("events"));
        }
    }

    @Test
    void thatAPageIsTriedWithNothingSent() {
        try (SpecificationCase events = events()) {
            TriedPage page = events.dryRun(EVENTS, "events", Answer.json(FIRST));

            assertNull(page.failure(), page.failure());
            assertEquals(API + "/events?kind=all&page=1", page.url());
            assertEquals(List.of("a", "b"), page.positions());
            assertEquals("2", page.next());
            assertTrue(page.keptPage().contains("\"kind\":\"page\"") && page.keptPage().contains("\"page\":1"),
                    page::keptPage);

            TriedPage second = events.dryRun(EVENTS, "events", Answer.json(LAST), Map.of("kind", "new"),
                    Map.of("page", 2));
            assertEquals(API + "/events?kind=new&page=2", second.url());
            assertEquals(List.of(), events.source().lines());
        }
    }

    @Test
    void thatAnInterruptedRunResumesToTheSameStream() throws InterruptedException {
        try (SpecificationCase events = events()) {
            events.assertResumes(EVENTS, "events", "c");

            assertEquals(List.of("a", "b", "c", "d"), events.positions("events"));
        }
    }

    // a position no run writes would check nothing
    @Test
    void thatAResumeAtAPositionTheTextDoesNotWriteFails() {
        try (SpecificationCase events = events()) {
            AssertionError failure = assertThrows(AssertionError.class,
                    () -> events.assertResumes(EVENTS, "events", "z"));
            assertTrue(failure.getMessage().contains("writes the position z"), failure::getMessage);
        }
    }

    // a source that answers the resume with other entries than the first run breaks the guarantees
    @Test
    void thatAResumeThatWritesAnotherStreamFails() {
        try (SpecificationCase events = SpecificationCase.open().scripted(API)) {
            events.source().script(request -> "1".equals(request.query("page"))
                    ? Answer.json("{\"entries\": [{\"id\": \"a\", \"asked\": " + request.repeat() + "}], \"next\": 2}")
                    : Answer.json(LAST));

            AssertionError failure = assertThrows(AssertionError.class,
                    () -> events.assertResumes(EVENTS, "events", "c"));
            assertTrue(failure.getMessage().contains("prefix"), failure::getMessage);
        }
    }
}
