package io.descoped.dc.collectors.confluence.changes;

import io.descoped.dc.collectors.confluence.Confluence;
import io.descoped.dc.collectors.confluence.simulator.Atlassian;
import io.descoped.dc.collectors.confluence.simulator.ConfluenceSite;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/*
 * Golden runs of what changed: the runs after a harvest, into the same topic, which read what changed since each
 * listing's pass before started (its carried since, less ten minutes), and a window the task gives by hand, against the
 * simulated Atlassian (Atlassian), each run on the simulator's clock, which stands still where a test puts it, and of
 * the text of the service account's OAuth 2.0 login, unedited.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class ChangesGoldenRunTest {

    static final String CHANGED = "confluence-changed";
    // the time of the first run of every test here
    static final Instant EIGHT = Instant.parse("2026-12-10T08:00:00Z");
    static final String DETAIL = "?status=%s&body-format=export_view&include-labels=true&include-properties=true";

    @TempDir
    Path secretsDir;

    final Atlassian atlassian = new Atlassian();

    // a window the task gives by hand: each listing is newest change first, so it ends at the first page with nothing
    // changed since; the pages and blog posts of this window are none, so their listings are one request each, and the
    // spaces, which have no change time, are all listed
    @Test
    @Timeout(120)
    void aWindowTheTaskGivesReadsWhatChangedSince() throws Exception {
        atlassian.clock().stand(EIGHT);
        try (SpecificationCase engineCase = Confluence.open(atlassian, secretsDir)) {
            engineCase.parameter("since", "2026-05-04T15:15:00.000Z").run(Confluence.spec(Confluence.OAUTH))
                    .assertCompleted();
            List<String> positions = Confluence.positions(Confluence.snapshot(engineCase, Confluence.TOPIC));
            assertEquals(List.of("space/10001/current/ENG", "space/10002/current/HR", "space/10003/archived/OLD",
                    "attachment/att600002/2/current", "attachment/att600007/1/current", "attachment/att600006/1/current",
                    "attachment/att600005/1/current",
                    "footer-comment/500003/2/current", "footer-comment/500005/1/current", "footer-comment/500004/1/current",
                    "footer-comment/500002/1/current", "footer-comment/500001/1/current", "inline-comment/510003/1/current",
                    "inline-comment/510002/1/current", "inline-comment/510001/1/current"), positions);
            List<String> requests = atlassian.gateway().requests();
            assertEquals(1, requests.stream().filter(request -> request.startsWith("GET /wiki/api/v2/pages?")).count());
            assertEquals(1, requests.stream().filter(request -> request.startsWith("GET /wiki/api/v2/blogposts?")).count());
            assertEquals(0, requests.stream().filter(request -> request.startsWith("GET /wiki/api/v2/pages/")).count());
        }
    }

    // a run of the OAuth text at a time, and the positions it added to the topic
    List<String> runAt(Instant now, SpecificationCase engineCase) throws InterruptedException {
        int before = Confluence.positions(Confluence.snapshot(engineCase, Confluence.TOPIC)).size();
        atlassian.clock().stand(now);
        atlassian.gateway().reset();
        engineCase.run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
        List<String> after = Confluence.positions(Confluence.snapshot(engineCase, Confluence.TOPIC));
        return after.subList(before, after.size());
    }

    // the runs after the full harvest, into the same topic: a page edited five minutes before the first run (which the
    // first run writes), then, after the first run, a page edited, a page trashed (in a site where a status change moves
    // the modified date, item V2), a file replaced, a comment added and a space renamed. The second run, three minutes
    // after the first, reads each listing from ten minutes before the first run started: it writes the four new
    // positions, skips the page edited before the first run, which the first wrote, and of the spaces, whose name is
    // no part of their position, writes none. The third, three minutes after the second, which is closer than the ten
    // minutes, reads from ten minutes before the second: it writes nothing, neither what the second wrote nor the page
    // the second skipped as the first's. An entry a run skips makes no calls: the second run asks only the details
    // and the file of what it writes, and the third asks none
    @Test
    @Timeout(120)
    void laterRunsWriteWhatChanged() throws Exception {
        ConfluenceSite site = atlassian.site();
        site.statusChangesModifiedDate(true);
        try (SpecificationCase engineCase = Confluence.open(atlassian, secretsDir)) {
            atlassian.clock().stand(EIGHT.minusSeconds(300));
            site.edit("300002", "Edited before the first run");
            assertEquals(32, runAt(EIGHT, engineCase).size());

            atlassian.clock().stand(EIGHT.plusSeconds(60));
            site.edit("300003", "Edited after the first run");
            site.status("300004", "trashed");
            site.replaceFile("att600003");
            site.addFooterComment("500006", "300001", "A comment after the first run");
            site.renameSpace("HR", "People");
            assertEquals(List.of("page/300004/1/trashed", "page/300003/3/current", "attachment/att600003/2/current",
                    "footer-comment/500006/1/current"), runAt(EIGHT.plusSeconds(180), engineCase));
            List<String> calls = List.of("GET /wiki/api/v2/pages/300003" + DETAIL.formatted("current"),
                    "GET /wiki/api/v2/pages/300004" + DETAIL.formatted("trashed"),
                    "GET /wiki/rest/api/content/300002/child/attachment/att600003/download?version=2&status=current");
            assertEquals(calls, calls(atlassian.gateway().requests()));

            assertEquals(List.of(), runAt(EIGHT.plusSeconds(360), engineCase));
            assertEquals(List.of(), calls(atlassian.gateway().requests()));

            Confluence.assertGolden(Confluence.snapshot(engineCase, Confluence.TOPIC), CHANGED, "stream.txt");
            Confluence.assertGolden(Confluence.snapshot(engineCase, Confluence.TOPIC + "-pages"), CHANGED, "pages.txt");
        }
    }

    // the details and the downloads of a run, sorted: they run at the same time
    static List<String> calls(List<String> requests) {
        return requests.stream().filter(request -> request.startsWith("GET /wiki/api/v2/pages/")
                || request.startsWith("GET /wiki/api/v2/blogposts/")
                || request.startsWith("GET /wiki/rest/api/content/")).sorted().toList();
    }
}
