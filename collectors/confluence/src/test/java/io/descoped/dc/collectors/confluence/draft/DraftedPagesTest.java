package io.descoped.dc.collectors.confluence.draft;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.collectors.confluence.Confluence;
import io.descoped.dc.collectors.confluence.simulator.Atlassian;
import io.descoped.dc.collectors.confluence.simulator.ConfluenceGateway;
import io.descoped.dc.collectors.confluence.simulator.ConfluenceSite;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.draft.Drafts;
import io.descoped.dc.testkit.plugin.PluginCheck;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The test of truth of the reader openapi: the draft of GET /pages from an OpenAPI document in the shape of
 * Confluence's REST API v2 (documents/confluence-shaped.json, made up in the published document's shape, since
 * Atlassian's terms grant no licence to keep a cut of it, a copy of the one the reader's tests keep, with its notice
 * beside it), run against the collector's simulator beside the collector's own text, confluence-spec.dc.
 *
 * The draft's source is the site (the document's server, https://<your-domain>/wiki/api/v2, given as the simulator's
 * site), which the simulated gateway answers at the site's own origin, as Confluence Cloud does: _links.next is a path
 * from the site's origin (item V5 of the collector's README), which the draft's source, the origin, takes as it is.
 *
 * What the draft gets right, which the test holds: the source and the whole paths, the start with limit=250 (the
 * limit's maximum), the items in results, the paging by _links.next to the last page, and a key of the id and the
 * version.number. Reviewed as its comments ask (the status, the sort, the body and a key with the status), it gives
 * the collector's positions of pages, the same in the same order.
 *
 * Where the two cannot match, the test asserts what the draft gives, and these are the differences:
 * - the login: the document declares HTTP Basic and OAuth 2.0 by authorization code; the draft writes Basic from a
 *   secret and leaves the authorization code to a journey. The simulated gateway takes a Bearer token alone, so the
 *   review gives the draft's header the scoped API token as a Bearer, as the collector's token text sends it. The
 *   client credentials login the collector uses comes from Atlassian's issuer metadata, which the document does not
 *   name.
 * - the source: the collector reads the gateway, https://api.atlassian.com/ex/confluence/<cloud id>; the document names
 *   the site.
 * - the statuses: the draft sets no status, so the listing gives Confluence's default, current and archived pages; the
 *   collector asks for trashed and deleted pages too.
 * - the order: the draft sets no sort, so the simulator gives its default, by id; the collector sorts by
 *   -modified-date. Which order a tenant gives without a sort is item V1.
 * - the key: the draft's is <id>@<version>; the collector's page/<id>/<version>/<status>, so a change of status alone
 *   is a position of its own.
 * - the body: the draft sets no body-format, so its entries have no body; the collector's are stored with the body in
 *   storage, and a detail of each page with its export_view, its labels and its properties (page-detail), which no
 *   document declares as part of a listing.
 * - later runs: the draft carries nothing, so a later run asks the feed's last page again and writes what it gained, as
 *   its comment says; the collector carries since (started minus 10m) with select(.version.createdAt >= $since), which
 *   the document cannot say, and writes each page changed since its run before.
 *
 * The collector's text and the drafts run in cases of their own, as a task gives the collector's text the cloud id, a
 * parameter the drafts do not have; both serve the one simulated Atlassian.
 */
class DraftedPagesTest {

    static final Instant EIGHT = Instant.parse("2026-12-10T08:00:00Z");
    static final String SITE = ConfluenceSite.SITE_BASE.substring(0, ConfluenceSite.SITE_BASE.indexOf("/wiki"));
    static final String DRAFTED = "confluence-v2";
    static final String REVIEWED = "confluence-v2-reviewed";
    static final Set<String> DEFAULT_STATUSES = Set.of("current", "archived");
    static final String BASIC = "header Authorization = \"Basic ${basicAuth}\"";
    static final String BEARER = "header Authorization = \"Bearer ${basicAuth}\"";
    static final Path DOCUMENT = Path.of("src/test/resources/documents/confluence-shaped.json");

    @TempDir
    Path secretsDir;

    final Atlassian atlassian = new Atlassian();

    // the case of the collector's text
    SpecificationCase collector() throws IOException {
        return Confluence.open(atlassian, Files.createDirectories(secretsDir.resolve("collector")));
    }

    // the case of the drafts: the draft's secret, the scoped token, bound to the site
    SpecificationCase drafts() throws IOException {
        return Confluence.serving(atlassian, Files.createDirectories(secretsDir.resolve("drafts")),
                Map.of("basicAuth", ConfluenceGateway.SCOPED_TOKEN)).bindOrigins("basicAuth", SITE);
    }

    // the draft from the document, the collector's full harvest, then the draft as drafted and as reviewed, each into
    // a topic of its own on the same site
    @Test
    @Timeout(120)
    void theDraftGetsTheFeedsShapeAndTheCommentsNameTheRest() throws Exception {
        atlassian.clock().stand(EIGHT);
        String draft = reviewedLogin(Drafts.draft(openapi(), document(), List.of("/pages"), "CONFLUENCE-V2", null)
                .text());
        assertTrue(draft.contains("    start link = \"/wiki/api/v2/pages?limit=250\"\n"), draft);
        assertTrue(draft.contains("    items jq '.results[]' key jq '(.id | tostring) + \"@\" + (.version.number //"
                + " \"deleted\" | tostring)' {\n"), draft);
        assertTrue(draft.contains("    next link = jq '._links.next'\n"), draft);
        try (SpecificationCase collector = collector(); SpecificationCase drafts = drafts()) {
            collector.run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
            List<String> collected = pages(positions(collector, Confluence.TOPIC));
            assertEquals(12, collected.size(), collected.toString());

            atlassian.gateway().reset();
            drafts.run(draft).assertCompleted();
            List<String> drafted = positions(drafts, DRAFTED);
            assertEquals(defaultsById(collected), drafted, "the draft lists the default statuses, by id");
            assertFalse(drafted.isEmpty(), "the draft lists pages");
            List<String> requests = atlassian.gateway().requests();
            assertEquals("GET /wiki/api/v2/pages?limit=250", requests.getFirst());
            assertTrue(requests.stream().skip(1).allMatch(request -> request.startsWith("GET /wiki/api/v2/pages?cursor=")),
                    requests.toString());
            assertTrue(atlassian.gateway().seen().stream().allMatch(request -> request.status() == 200),
                    "the draft follows _links.next to the last page");

            drafts.run(reviewed(draft)).assertCompleted();
            assertEquals(collected, positions(drafts, REVIEWED), "reviewed, the draft gives the collector's"
                    + " positions of pages in the same order");
        }
    }

    // a later run after a page is edited: the collector writes the new version from what it carried; the draft asks its
    // last page again and writes nothing, since the page it lists by id first is on its first page
    @Test
    @Timeout(120)
    void aLaterRunOfTheDraftAsksItsLastPageAgain() throws Exception {
        atlassian.clock().stand(EIGHT);
        String draft = reviewedLogin(Drafts.draft(openapi(), document(), List.of("/pages"), "CONFLUENCE-V2", null)
                .text());
        try (SpecificationCase collector = collector(); SpecificationCase drafts = drafts()) {
            collector.run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
            drafts.run(draft).assertCompleted();
            List<String> first = positions(drafts, DRAFTED);

            atlassian.clock().stand(EIGHT.plusSeconds(60));
            atlassian.site().edit("300001", "Edited after the first run");
            atlassian.clock().stand(EIGHT.plusSeconds(180));
            List<String> before = positions(collector, Confluence.TOPIC);
            collector.run(Confluence.spec(Confluence.OAUTH)).assertCompleted();
            List<String> after = positions(collector, Confluence.TOPIC);
            assertEquals(List.of("page/300001/4/current"), pages(after.subList(before.size(), after.size())));

            atlassian.gateway().reset();
            drafts.run(draft).assertCompleted();
            assertEquals(first, positions(drafts, DRAFTED), "the edit on the draft's first page is not seen");
            List<String> requests = atlassian.gateway().requests();
            assertEquals(1, requests.size(), requests.toString());
            assertTrue(requests.getFirst().startsWith("GET /wiki/api/v2/pages?cursor="), requests.toString());
        }
    }

    // the review the draft needs before it runs here: the simulated gateway takes a Bearer token alone
    private static String reviewedLogin(String draft) {
        assertTrue(draft.contains(BASIC), draft);
        return draft.replace(BASIC, BEARER);
    }

    // the review the draft's comments ask for, as the collector made it: the statuses, the sort and the body its
    // listing asks for, and a key with the status, in a topic of its own
    private static String reviewed(String draft) {
        String start = "start link = \"/wiki/api/v2/pages?limit=250\"";
        String key = "key jq '(.id | tostring) + \"@\" + (.version.number // \"deleted\" | tostring)'";
        String topic = "topic \"" + DRAFTED + "\"";
        assertTrue(draft.contains(start) && draft.contains(key) && draft.contains(topic), draft);
        return draft.replace(start, "start link = \"/wiki/api/v2/pages?limit=250&sort=-modified-date"
                        + "&body-format=storage&status=current&status=archived&status=trashed&status=deleted\"")
                .replace(key, "key jq '\"page/\" + .id + \"/\" + (.version.number | tostring) + \"/\" + .status'")
                .replace(topic, "topic \"" + REVIEWED + "\"");
    }

    // the collector's positions of pages of the default statuses, as the draft keys them, by id
    private static List<String> defaultsById(List<String> collected) {
        return collected.stream().map(position -> position.split("/"))
                .filter(parts -> DEFAULT_STATUSES.contains(parts[3]))
                .sorted(Comparator.comparing(parts -> parts[1]))
                .map(parts -> parts[1] + "@" + parts[2])
                .toList();
    }

    private static List<String> pages(List<String> positions) {
        return positions.stream().filter(position -> position.startsWith("page/")).toList();
    }

    private static List<String> positions(SpecificationCase engineCase, String topic) throws InterruptedException {
        return Confluence.positions(Confluence.snapshot(engineCase, topic));
    }

    private static ApiDocument document() throws IOException {
        return new ApiDocument("confluence-shaped.json", Files.readAllBytes(DOCUMENT), SITE + "/wiki/api/v2");
    }

    // the reader openapi, as dc finds it among the providers
    private static ApiDocumentReader openapi() {
        return PluginCheck.provider(ApiDocumentReader.class, "io.descoped.dc.apidoc.openapi");
    }
}
