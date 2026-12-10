package io.descoped.dc.collectors.confluence;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.nio.file.Path;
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
 * and metadata). Each run takes the text of its specification (Specifications), read into the model.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class ConfluenceGoldenRunTest {

    static final String GOLDEN = "confluence-full";
    static final String DETAIL = "?status=%s&body-format=export_view&include-labels=true&include-properties=true";
    static final String LISTINGS = "?limit=250&sort=-modified-date";

    @Inject
    TestServer testServer;

    @TempDir
    Path secretsDir;

    @BeforeEach
    void reset() {
        ConfluenceSources.reset();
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
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of("since", "2026-05-04T15:15:00.000Z", "harvest", "window"), null);
            String snapshot = Harvest.snapshot(contentStore, "confluence-" + ConfluenceSite.CLOUD_ID + "-window");
            List<String> positions = snapshot.lines().filter(line -> line.startsWith("position ")).map(line -> line.substring(9)).toList();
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
}
