package io.descoped.dc.collectors.confluence.harvest;

import io.descoped.dc.collectors.confluence.Confluence;
import io.descoped.dc.collectors.confluence.simulator.Atlassian;
import io.descoped.dc.collectors.confluence.simulator.ConfluenceGateway;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.StreamGuarantees;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden runs of a harvest: the full harvest of the made-up site (ConfluenceSite: 3 spaces, 12 pages, 2 blog posts,
 * 7 attachments, 8 comments, listed 4 to a page) by the specification of the service account's OAuth 2.0 login and by
 * the one of its scoped API token, against the simulated Atlassian (Atlassian, built from Atlassian's published OpenAPI
 * files and metadata), and a harvest stopped in its attachments and resumed. Each run takes the text of its
 * specification, unedited, on the simulator's clock, which stands still where a test puts it.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
class HarvestGoldenRunTest {

    static final String GOLDEN = Confluence.FULL;
    static final String RESUMED = "confluence-resumed";
    // the time of the first run of every test here
    static final Instant EIGHT = Instant.parse("2026-12-10T08:00:00Z");
    static final String DETAIL = "?status=%s&body-format=export_view&include-labels=true&include-properties=true";
    static final String LISTINGS = "?limit=250&sort=-modified-date";

    @TempDir
    Path secretsDir;

    final Atlassian atlassian = new Atlassian();

    SpecificationCase open() {
        atlassian.clock().stand(EIGHT);
        return Confluence.open(atlassian, secretsDir);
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
        try (SpecificationCase engineCase = open()) {
            engineCase.run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
            assertRequests(atlassian.gateway().requests());
            assertEquals(List.of("GET /.well-known/oauth-authorization-server", "POST /oauth/token"),
                    atlassian.issuer().requests().stream().map(OAuthIssuer.Received::line).toList());
            Confluence.assertGolden(Confluence.snapshot(engineCase, Confluence.TOPIC), GOLDEN, "stream.txt");
            Confluence.assertGolden(Confluence.snapshot(engineCase, Confluence.TOPIC + "-pages"), GOLDEN, "pages.txt");
        }
    }

    // the text of the scoped API token asks for the same, and its stream is the same stream: only the login differs, and
    // the issuer is never asked
    @Test
    @Timeout(120)
    void tokenHarvestIsTheSameStream() throws Exception {
        try (SpecificationCase engineCase = open()) {
            engineCase.run(Confluence.spec(Confluence.TOKEN)).assertCompleted();
            assertRequests(atlassian.gateway().requests());
            assertEquals(List.of(), atlassian.issuer().requests());
            assertTrue(atlassian.gateway().seen().stream()
                    .allMatch(request -> ("Bearer " + ConfluenceGateway.SCOPED_TOKEN).equals(request.authorization())));
            Confluence.assertGolden(Confluence.snapshot(engineCase, Confluence.TOPIC), GOLDEN, "stream.txt");
            Confluence.assertGolden(Confluence.snapshot(engineCase, Confluence.TOPIC + "-pages"), GOLDEN, "pages.txt");
        }
    }

    // a harvest stopped in its attachments by the task's limit, and the run that resumes it in the same topic: the
    // listings that ended list again from what they carried and write nothing, the attachments go on where they
    // stopped, and the comments start; the stream is the full harvest's, each position once
    @Test
    @Timeout(120)
    void aHarvestStoppedInItsAttachmentsResumes() throws Exception {
        List<String> reference;
        try (SpecificationCase engineCase = open()) {
            engineCase.run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
            reference = messages(Confluence.snapshot(engineCase, Confluence.TOPIC));
        }
        Atlassian again = new Atlassian();
        again.clock().stand(EIGHT);
        try (SpecificationCase engineCase = Confluence.open(again, secretsDir)) {
            engineCase.limit(26).run(Confluence.spec(Confluence.OAUTH));
            List<String> interrupted = messages(Confluence.snapshot(engineCase, Confluence.TOPIC));
            assertTrue(interrupted.getLast().startsWith("position attachment/"), interrupted.getLast());

            again.clock().stand(EIGHT.plusSeconds(600));
            engineCase.noLimit().run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
            String resumed = Confluence.snapshot(engineCase, Confluence.TOPIC);
            assertEquals(List.of(), StreamGuarantees.broken(reference, interrupted, messages(resumed), message ->
                    message.lines().findFirst().orElseThrow()));
            Confluence.assertGolden(resumed, GOLDEN, "stream.txt");
            Confluence.assertGolden(Confluence.snapshot(engineCase, Confluence.TOPIC + "-pages"), RESUMED, "pages.txt");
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
