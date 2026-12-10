package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Pins of the task's limit on the stream, the worker's stopAtNumberOfIterations (E15 of the engine inventory; X9 for
 * how it counts), on the engine as it is. A caller gives it to the worker beside the text (EngineCase.Settings), and
 * the worker's configuration gives its default (data.collector.task.limit). It counts one for each entry fanned out
 * and one for each page after the first, so on pages of 10 a limit of 26 writes 24 entries. Each test is the text of a specification (EngineCase) against a
 * source it scripts: five pages of ten entries (positions 1 to 50), then an empty page.
 */
@ExtendWith(TestServerExtension.class)
class IterationLimitPinsTest {

    static final String TOPIC = "limit";
    static final String PAGE_0 = "GET /items?page=0";

    static final String SPECIFICATION = """
            specification LIMIT "limit" {
              uses api 1, jq 1
              topic "limit"
              parameter nextPage = "0"

              feed loop "https://source.test/items?page=${fromPage}" {
                start fromPage = "${nextPage}"
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next fromPage = jq '.next'
              }
            }
            """;

    @Inject
    TestServer testServer;

    // pages of 10 (positions 10p+1 to 10p+10), five of them, then an empty page
    static Answer pagesOfTen(Received request) {
        int page = Integer.parseInt(request.query("page"));
        if (page >= 5) {
            return Answer.json("""
                    {"items": []}""");
        }
        String items = IntStream.rangeClosed(10 * page + 1, 10 * page + 10).mapToObj("{\"id\": \"%d\"}"::formatted)
                .collect(Collectors.joining(", "));
        return Answer.json("""
                {"items": [%s], "next": "%d"}""".formatted(items, page + 1));
    }

    static List<String> positions(int from, int to) {
        return IntStream.rangeClosed(from, to).mapToObj(Integer::toString).toList();
    }

    static List<String> pages(int count) {
        return IntStream.range(0, count).mapToObj(page -> "GET /items?page=" + page).toList();
    }

    // runs the feed with the worker's limit, or none, and the default limit of the configuration, or none; it
    // completes. A case whose run does not complete is closed here, because the test's try does not own it yet
    EngineCase limited(Integer limit, String byDefault) throws InterruptedException {
        EngineCase engineCase = EngineCase.of(testServer);
        try {
            engineCase.source().script(IterationLimitPinsTest::pagesOfTen);
            engineCase.settings().stopAtNumberOfIterations(limit);
            if (byDefault != null) {
                engineCase.settings().configure("data.collector.task.limit", byDefault);
            }
            assertEquals(WorkerStatus.COMPLETED, engineCase.run(SPECIFICATION).status());
            return engineCase;
        } catch (InterruptedException | RuntimeException | Error e) {
            engineCase.close();
            throw e;
        }
    }

    // E15, X9: a limit of 26 writes 24 entries (page 2 is cut after four), keeps the two whole pages and asks for no
    // page after the cut one
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAWorkerLimitOf26WritesTwentyFourEntries() throws Exception {
        try (EngineCase engineCase = limited(26, null)) {
            assertEquals(positions(1, 24), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1"), engineCase.pages(TOPIC));
            assertEquals(pages(3), engineCase.source().lines());
        }
    }

    // E15, X9: a limit of 30 writes 28 entries
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAWorkerLimitOf30WritesTwentyEightEntries() throws Exception {
        try (EngineCase engineCase = limited(30, null)) {
            assertEquals(positions(1, 28), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1"), engineCase.pages(TOPIC));
            assertEquals(pages(3), engineCase.source().lines());
        }
    }

    // E15: a limit of 5 cuts the first page after five entries: the page is not kept
    @Test
    @Timeout(120)
    void thatAWorkerLimitOf5WritesFiveEntries() throws Exception {
        try (EngineCase engineCase = limited(5, null)) {
            assertEquals(positions(1, 5), engineCase.positions(TOPIC));
            assertEquals(List.of(), engineCase.pages(TOPIC));
            assertEquals(List.of(PAGE_0), engineCase.source().lines());
        }
    }

    // E15: the task's limit wins over the default of the configuration, the larger and the smaller: a task's 5 with
    // a default of 26 writes five entries, a task's 26 with a default of 5 writes 24, and a task without a limit has
    // the default
    @Test
    @Timeout(120)
    void thatTheTasksLimitWinsOverTheDefault() throws Exception {
        try (EngineCase engineCase = limited(5, "26")) {
            assertEquals(positions(1, 5), engineCase.positions(TOPIC));
        }
        try (EngineCase engineCase = limited(26, "5")) {
            assertEquals(positions(1, 24), engineCase.positions(TOPIC));
            assertEquals(List.of("0", "1"), engineCase.pages(TOPIC));
        }
        try (EngineCase engineCase = limited(null, "5")) {
            assertEquals(positions(1, 5), engineCase.positions(TOPIC));
        }
    }
}
