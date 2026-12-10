package io.descoped.dc.collectors.confluence;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.StreamGuarantees;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden runs: the full harvest of the made-up site (ConfluenceSite: 3 spaces, 12 pages, 2 blog posts, 7 attachments,
 * 8 comments, listed 4 to a page) by the specification of the service account's OAuth 2.0 login and by the one of its
 * scoped API token, against the simulated Atlassian (ConfluenceSources, built from Atlassian's published OpenAPI files
 * and metadata); the runs after it, into the same topic, which read what changed since each listing's pass before
 * started (its carried since, less ten minutes); and a harvest stopped in its attachments and resumed. Each run takes
 * the text of its specification (Specifications), read into the model, on the simulator's clock, which stands still
 * where a test puts it.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class ConfluenceGoldenRunTest {

    static final String GOLDEN = "confluence-full";
    static final String CHANGED = "confluence-changed";
    static final String RESUMED = "confluence-resumed";
    // the time of the first run of every test here
    static final Instant EIGHT = Instant.parse("2026-12-10T08:00:00Z");
    static final String DETAIL = "?status=%s&body-format=export_view&include-labels=true&include-properties=true";
    static final String LISTINGS = "?limit=250&sort=-modified-date";

    @Inject
    TestServer testServer;

    @TempDir
    Path secretsDir;

    @BeforeEach
    void reset() {
        ConfluenceSources.reset();
        ConfluenceSources.clock().stand(EIGHT);
    }

    Map<String, String> configuration() {
        return Harvest.configuration(testServer, secretsDir, Map.of());
    }

    // the requests of a full harvest, in the order the text asks for them: the one that proves the login, then each
    // listing to its last page in its turn (the first request of each listing is where the listings are told apart),
    // and the details and the downloads that the pages and the attachments call, which run at the same time and are
    // therefore held as sets
    static void assertRequests(List<String> requests) {
        assertEquals(30, requests.size(), requests.toString());
        assertEquals("GET /wiki/api/v2/spaces?limit=1", requests.get(0));
        List<String> starts = new ArrayList<>();
        for (String start : List.of("spaces?limit=250&description-format=plain", "pages" + LISTINGS, "blogposts" + LISTINGS,
                "attachments" + LISTINGS, "footer-comments" + LISTINGS, "inline-comments" + LISTINGS)) {
            starts.add("GET /wiki/api/v2/" + start);
        }
        List<Integer> at = starts.stream().map(start -> {
            int index = -1;
            for (int i = 0; i < requests.size(); i++) {
                if (requests.get(i).startsWith(start)) {
                    index = i;
                    break;
                }
            }
            return index;
        }).toList();
        assertEquals(at.stream().sorted().toList(), at, "each listing starts after the one before it");
        assertTrue(at.stream().allMatch(index -> index > 0), at.toString());

        TreeSet<String> pageDetails = new TreeSet<>();
        TreeSet<String> blogPostDetails = new TreeSet<>();
        TreeSet<String> downloads = new TreeSet<>();
        for (String request : requests) {
            if (request.startsWith("GET /wiki/api/v2/pages/")) {
                pageDetails.add(request);
            } else if (request.startsWith("GET /wiki/api/v2/blogposts/")) {
                blogPostDetails.add(request);
            } else if (request.startsWith("GET /wiki/rest/api/content/")) {
                downloads.add(request);
            }
        }
        assertEquals(12, pageDetails.size());
        assertEquals("GET /wiki/api/v2/pages/300001" + DETAIL.formatted("current"), pageDetails.first());
        assertEquals("GET /wiki/api/v2/pages/300012" + DETAIL.formatted("trashed"), pageDetails.last());
        assertEquals(List.of("GET /wiki/api/v2/blogposts/400001" + DETAIL.formatted("current"),
                "GET /wiki/api/v2/blogposts/400002" + DETAIL.formatted("current")), List.copyOf(blogPostDetails));
        // the attachment over the most of a body is not downloaded
        assertEquals(List.of(
                "GET /wiki/rest/api/content/300001/child/attachment/att600001/download?version=1&status=current",
                "GET /wiki/rest/api/content/300001/child/attachment/att600002/download?version=2&status=current",
                "GET /wiki/rest/api/content/300002/child/attachment/att600003/download?version=1&status=current",
                "GET /wiki/rest/api/content/300007/child/attachment/att600004/download?version=1&status=archived",
                "GET /wiki/rest/api/content/400001/child/attachment/att600005/download?version=1&status=current"),
                List.copyOf(downloads));
    }

    // the grant, one request to prove the login, each listing to its last page, a detail for each page and blog post,
    // a download for each attachment but the one over the most of a body
    @Test
    @Timeout(120)
    void fullHarvest() throws Exception {
        Map<String, String> configuration = configuration();
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
            assertRequests(ConfluenceSources.confluence().requests());
            assertEquals(List.of("GET /.well-known/oauth-authorization-server", "POST /oauth/token"),
                    ConfluenceSources.issuer().requests());
            Harvest.assertGolden(Harvest.snapshot(contentStore, Harvest.TOPIC), GOLDEN, "stream.txt");
            Harvest.assertGolden(Harvest.snapshot(contentStore, Harvest.TOPIC + "-pages"), GOLDEN, "pages.txt");
        }
    }

    // the text of the scoped API token asks for the same, and its stream is the same stream: only the login differs, and
    // the issuer is never asked
    @Test
    @Timeout(120)
    void tokenHarvestIsTheSameStream() throws Exception {
        Map<String, String> configuration = configuration();
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(Harvest.TOKEN, configuration, contentStore, Map.of(), null);
            assertRequests(ConfluenceSources.confluence().requests());
            assertEquals(List.of(), ConfluenceSources.issuer().requests());
            assertTrue(ConfluenceSources.confluence().seen().stream()
                    .allMatch(request -> ("Bearer " + ConfluenceSimulator.SCOPED_TOKEN).equals(request.authorization())));
            Harvest.assertGolden(Harvest.snapshot(contentStore, Harvest.TOPIC), GOLDEN, "stream.txt");
            Harvest.assertGolden(Harvest.snapshot(contentStore, Harvest.TOPIC + "-pages"), GOLDEN, "pages.txt");
        }
    }

    // a window the task gives by hand: each listing is newest change first, so it ends at the first page with nothing
    // changed since; the pages and blog posts of this window are none, so their listings are one request each, and the
    // spaces, which have no change time, are all listed
    @Test
    @Timeout(120)
    void aWindowTheTaskGivesReadsWhatChangedSince() throws Exception {
        Map<String, String> configuration = configuration();
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of("since", "2026-05-04T15:15:00.000Z"), null);
            List<String> positions = positions(Harvest.snapshot(contentStore, Harvest.TOPIC));
            assertEquals(List.of("space/10001/current/ENG", "space/10002/current/HR", "space/10003/archived/OLD",
                    "attachment/att600002/2/current", "attachment/att600007/1/current", "attachment/att600006/1/current",
                    "attachment/att600005/1/current",
                    "footer-comment/500003/2/current", "footer-comment/500005/1/current", "footer-comment/500004/1/current",
                    "footer-comment/500002/1/current", "footer-comment/500001/1/current", "inline-comment/510003/1/current",
                    "inline-comment/510002/1/current", "inline-comment/510001/1/current"), positions);
            List<String> requests = ConfluenceSources.confluence().requests();
            assertEquals(1, requests.stream().filter(request -> request.startsWith("GET /wiki/api/v2/pages?")).count());
            assertEquals(1, requests.stream().filter(request -> request.startsWith("GET /wiki/api/v2/blogposts?")).count());
            assertEquals(0, requests.stream().filter(request -> request.startsWith("GET /wiki/api/v2/pages/")).count());
        }
    }

    // the positions of a snapshot, in the order of the stream
    static List<String> positions(String snapshot) {
        return snapshot.lines().filter(line -> line.startsWith("position ")).map(line -> line.substring(9)).toList();
    }

    // a run of the OAuth text at a time, and the positions it added to the topic
    static List<String> runAt(Instant now, Map<String, String> configuration, ContentStore contentStore)
            throws InterruptedException {
        int before = positions(Harvest.snapshot(contentStore, Harvest.TOPIC)).size();
        ConfluenceSources.clock().stand(now);
        ConfluenceSources.confluence().reset();
        Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
        List<String> after = positions(Harvest.snapshot(contentStore, Harvest.TOPIC));
        return after.subList(before, after.size());
    }

    // the runs after the full harvest, into the same topic: a page edited five minutes before the first run (which the
    // first run writes), then, after the first run, a page edited, a page trashed (in a site where a status change moves
    // the modified date, item V2), a file replaced, a comment added and a space renamed. The second run, three minutes
    // after the first, reads each listing from ten minutes before the first run started: it writes the four new
    // positions, skips the page edited before the first run, which the first wrote, and of the spaces, whose name is
    // no part of their position, writes none. The third, three minutes after the second, which is closer than the ten
    // minutes, reads from ten minutes before the second: it writes nothing, neither what the second wrote nor the page
    // the second skipped as the first's. An entry a run skips still makes its calls, whose answers are dropped: the
    // details and the file of the overlap are asked again
    @Test
    @Timeout(120)
    void laterRunsWriteWhatChanged() throws Exception {
        Map<String, String> configuration = configuration();
        ConfluenceSite site = ConfluenceSources.site();
        site.statusChangesModifiedDate(true);
        try (ContentStore contentStore = Harvest.store(configuration)) {
            ConfluenceSources.clock().stand(EIGHT.minusSeconds(300));
            site.edit("300002", "Edited before the first run");
            assertEquals(32, runAt(EIGHT, configuration, contentStore).size());

            ConfluenceSources.clock().stand(EIGHT.plusSeconds(60));
            site.edit("300003", "Edited after the first run");
            site.status("300004", "trashed");
            site.replaceFile("att600003");
            site.addFooterComment("500006", "300001", "A comment after the first run");
            site.renameSpace("HR", "People");
            assertEquals(List.of("page/300004/1/trashed", "page/300003/3/current", "attachment/att600003/2/current",
                    "footer-comment/500006/1/current"), runAt(EIGHT.plusSeconds(180), configuration, contentStore));
            List<String> calls = List.of("GET /wiki/api/v2/pages/300002" + DETAIL.formatted("current"),
                    "GET /wiki/api/v2/pages/300003" + DETAIL.formatted("current"),
                    "GET /wiki/api/v2/pages/300004" + DETAIL.formatted("trashed"),
                    "GET /wiki/rest/api/content/300002/child/attachment/att600003/download?version=2&status=current");
            assertEquals(calls, calls(ConfluenceSources.confluence().requests()));

            assertEquals(List.of(), runAt(EIGHT.plusSeconds(360), configuration, contentStore));
            assertEquals(calls, calls(ConfluenceSources.confluence().requests()));

            Harvest.assertGolden(Harvest.snapshot(contentStore, Harvest.TOPIC), CHANGED, "stream.txt");
            Harvest.assertGolden(Harvest.snapshot(contentStore, Harvest.TOPIC + "-pages"), CHANGED, "pages.txt");
        }
    }

    // the details and the downloads of a run, sorted: they run at the same time
    static List<String> calls(List<String> requests) {
        return requests.stream().filter(request -> request.startsWith("GET /wiki/api/v2/pages/")
                || request.startsWith("GET /wiki/api/v2/blogposts/")
                || request.startsWith("GET /wiki/rest/api/content/")).sorted().toList();
    }

    // a harvest stopped in its attachments by the task's limit, and the run that resumes it in the same topic: the
    // listings that ended list again from what they carried and write nothing, the attachments go on where they
    // stopped, and the comments start; the stream is the full harvest's, each position once
    @Test
    @Timeout(120)
    void aHarvestStoppedInItsAttachmentsResumes() throws Exception {
        Map<String, String> configuration = configuration();
        List<String> reference;
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
            reference = messages(Harvest.snapshot(contentStore, Harvest.TOPIC));
        }
        ConfluenceSources.reset();
        ConfluenceSources.clock().stand(EIGHT);
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), 26);
            List<String> interrupted = messages(Harvest.snapshot(contentStore, Harvest.TOPIC));
            assertTrue(interrupted.getLast().startsWith("position attachment/"), interrupted.getLast());

            ConfluenceSources.clock().stand(EIGHT.plusSeconds(600));
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
            String resumed = Harvest.snapshot(contentStore, Harvest.TOPIC);
            assertEquals(List.of(), StreamGuarantees.broken(reference, interrupted, messages(resumed), message ->
                    message.lines().findFirst().orElseThrow()));
            Harvest.assertGolden(resumed, GOLDEN, "stream.txt");
            Harvest.assertGolden(Harvest.snapshot(contentStore, Harvest.TOPIC + "-pages"), RESUMED, "pages.txt");
        }
    }

    // the messages of a snapshot, each its position and its contents, without the manifests, which hold the time of
    // each request
    static List<String> messages(String snapshot) {
        List<String> messages = new ArrayList<>();
        StringBuilder message = null;
        for (String line : snapshot.lines().toList()) {
            if (line.startsWith("position ")) {
                if (message != null) {
                    messages.add(message.toString());
                }
                message = new StringBuilder(line);
            } else if (message != null && !line.startsWith("  manifest ")) {
                message.append('\n').append(line);
            }
        }
        if (message != null) {
            messages.add(message.toString());
        }
        return messages;
    }
}
