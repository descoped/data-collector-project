package io.descoped.dc.core;

import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * A feed without read-ahead, written as text (EngineCase) against a source it scripts (plan row 0.5c).
 *
 * - C3 (X1, C14): a feed without read-ahead (the default, 0) never read ahead, so it stopped after a first page that
 *   was not the last, and waited for ever. C6 (X2, E8) showed too: a stop did not end the wait; an interrupt did. Now
 *   it reads one page at a time and the run completes.
 */
class ReadAheadPinsTest {

    static final String FIRST_PAGE = "GET /items?page=0";
    static final String NOT_FOUND = """
            {"error": "not found"}""";
    // pages of 2, 1 and 0 entries
    static final List<String> PAGES = List.of("""
            {"items": [{"id": "1001"}, {"id": "1002"}], "page": {"number": 0}}""", """
            {"items": [{"id": "1003"}], "page": {"number": 1}}""", """
            {"items": [], "page": {"number": 2}}""");

    static Answer pages(Received request) {
        return "/items".equals(request.path())
                ? Answer.json(PAGES.get(Integer.parseInt(request.query("page"))))
                : Answer.json(404, NOT_FOUND);
    }

    // the pages of RecordedSourceTest, without its read-ahead
    static final String WITHOUT_READ_AHEAD = """
            specification C3 "no read-ahead" {
              uses api 1, jq 1
              topic "c3"

              feed loop "https://source.test/items?page=${fromPage}" {
                start fromPage = 0
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next fromPage = jq '.page.number' + 1
              }
            }
            """;

    // read-ahead 0 reads one page at a time, and the run completes
    @Test
    @Timeout(120)
    void thatAFeedWithoutReadAheadReadsOnePageAtATime() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(ReadAheadPinsTest::pages);
            assertEquals(RunStatus.COMPLETED, engineCase.run(WITHOUT_READ_AHEAD).status());
            assertEquals(List.of(FIRST_PAGE, "GET /items?page=1", "GET /items?page=2"), engineCase.source().lines());
            assertEquals(List.of("1001", "1002", "1003"), engineCase.positions("c3"));
            assertEquals(List.of("0", "1"), engineCase.pages("c3"));
        }
    }
}
