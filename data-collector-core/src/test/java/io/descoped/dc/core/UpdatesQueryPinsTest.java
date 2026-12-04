package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Pins of the jq queries the Enhetsregisteret updates feed (examples/specs/enhetsregisteret-updates-spec.dc) is read
 * with, on a feed of the same shape: the first position is the first update of a page of one ([0]?), the next
 * position is the last update of a page ([-1], with or without ?), and a page without updates has no _embedded at all,
 * which the items query guards with []?. Moved from the enhetsregisteret sample (SimpleEnhetregisterUpdatesTest),
 * which evaluated the queries on today's query handler; here they are written as text (EngineCase).
 *
 * The feed: the first page gives the update 100; from 100 the page holds the updates 100, 101 and 105; from 105 the
 * page has no updates and no _embedded.
 */
@ExtendWith(TestServerExtension.class)
class UpdatesQueryPinsTest {

    static final String TOPIC = "updates";
    static final String FIRST = "/updates?size=1";
    static final String FROM_100 = "/updates?oppdateringsid=100";
    static final String FROM_105 = "/updates?oppdateringsid=105";
    static final String GET = "GET ";
    static final String FIRST_UPDATE = "._embedded.oppdaterteEnheter[0]?.oppdateringsid";
    static final String GUARDED_ITEMS = "._embedded | .oppdaterteEnheter[]?";
    static final String LAST_UPDATE = "._embedded | .oppdaterteEnheter[-1] | .oppdateringsid";
    static final String NO_UPDATES = """
            {"_links": {"self": {"href": "https://source.test/updates?oppdateringsid=105&page=0&size=20"}},
             "page": {"size": 20, "totalElements": 0, "totalPages": 0, "number": 0}}""";

    // the feed. The blanks, in order: the query of the first position, the query of the items and the query of the
    // next position
    static final String FEED = """
            specification UPDATES "updates" {
              topic "updates"

              get first "https://source.test/updates?size=1" {
                call loop(nextPosition = jq '%s')
              }

              paginate loop {
                cursor fromPosition = nextPosition
                until nextPosition is null
                read-ahead 30
                keep-pages
                call page() require nextPosition
              }

              get page "https://source.test/updates?oppdateringsid=${nextPosition}" {
                items jq '%s' key jq '.oppdateringsid' {
                  store entry
                }
                next nextPosition = jq '%s'
              }
            }
            """;

    @Inject
    TestServer testServer;

    static String updates(long... ids) {
        StringBuilder updates = new StringBuilder();
        for (long id : ids) {
            if (!updates.isEmpty()) {
                updates.append(", ");
            }
            updates.append("""
                    {"oppdateringsid": %d, "endringstype": "Endring", "_links": {"enhet": {"href": "https://source.test/enheter/%d"}}}"""
                    .formatted(id, id));
        }
        return """
                {"_embedded": {"oppdaterteEnheter": [%s]}, "page": {"size": 20, "number": 0}}""".formatted(updates);
    }

    static Answer feed(Received request, String first) {
        return switch (request.target()) {
            case FIRST -> Answer.json(first);
            case FROM_100 -> Answer.json(updates(100, 101, 105));
            case FROM_105 -> Answer.json(NO_UPDATES);
            default -> Answer.text(404, "Not found");
        };
    }

    Ending run(EngineCase engineCase, String first, String firstQuery, String itemsQuery, String nextQuery) throws InterruptedException {
        engineCase.source().script(request -> feed(request, first));
        return engineCase.run(FEED.formatted(firstQuery, itemsQuery, nextQuery));
    }

    // the last update of a page gives the next position, written with ? on the last element or as a pipe without it;
    // the page from that position has no _embedded, so the guarded items give no entry and the next position is
    // null: the run ends there
    @ParameterizedTest
    @ValueSource(strings = {"._embedded.oppdaterteEnheter[-1]?.oppdateringsid", LAST_UPDATE})
    @Timeout(120)
    void thatTheLastUpdateOfAPageIsTheNextPosition(String nextQuery) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Ending ending = run(engineCase, updates(100), FIRST_UPDATE, GUARDED_ITEMS, nextQuery);
            assertEquals(Status.COMPLETED, ending.status(), () -> ending.causes().toString());
            assertEquals(List.of(GET + FIRST, GET + FROM_100, GET + FROM_105), engineCase.source().lines());
            assertEquals(List.of("100", "101", "105"), engineCase.positions(TOPIC));
        }
    }

    // the items query without its guard fails on the page that has no _embedded: jq cannot iterate over null. The run
    // fails there, after the entries of the page before are published
    @Test
    @Timeout(120)
    void thatItemsWithoutTheGuardFailOnAPageWithoutUpdates() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Ending ending = run(engineCase, updates(100), FIRST_UPDATE, "._embedded | .oppdaterteEnheter[]", LAST_UPDATE);
            assertEquals(Status.FAILED, ending.status());
            assertEquals("JsonQueryException: Cannot iterate over null (null)", ending.causes().getLast());
            assertEquals(List.of(GET + FIRST, GET + FROM_100, GET + FROM_105), engineCase.source().lines());
            assertEquals(List.of("100", "101", "105"), engineCase.positions(TOPIC));
        }
    }

    // a first page without updates: [0]? gives null, not a failure. The paginate asks for its first page all the same,
    // since its until is checked after a page (C1, C5), and the run fails there: a null cannot be written into the URL
    @Test
    @Timeout(120)
    void thatAFirstPageWithoutUpdatesGivesNoFirstPosition() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Ending ending = run(engineCase, updates(), FIRST_UPDATE, GUARDED_ITEMS, LAST_UPDATE);
            assertEquals(Status.FAILED, ending.status());
            assertEquals("EvaluationException: The expression ${nextPosition} in url is null: a null cannot be written into a text",
                    ending.causes().getLast());
            assertEquals(List.of(GET + FIRST), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }
}
