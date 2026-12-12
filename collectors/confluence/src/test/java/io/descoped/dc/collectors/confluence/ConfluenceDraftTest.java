package io.descoped.dc.collectors.confluence;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.api.internal.Providers;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.draft.Drafts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The test of truth of the reader openapi: the draft of GET /pages from an OpenAPI document in the shape of
 * Confluence's REST API v2 (confluence-shaped.json of the reader's tests, made up in the published document's shape,
 * since Atlassian's terms grant no licence to keep a cut of it), run against the collector's simulator beside the
 * collector's own text, confluence-spec.dc.
 *
 * The draft's source is the site (the document's server, https://<your-domain>/wiki/api/v2, given as the simulator's
 * site), which the test maps to the simulated gateway's path of the site's cloud id: _links.next is a path from the
 * site's origin (item V5 of the collector's README), which the draft's source, the origin, takes as it is.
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
 */
@ExtendWith(TestServerExtension.class)
class ConfluenceDraftTest {

    static final Instant EIGHT = Instant.parse("2026-12-10T08:00:00Z");
    static final String SITE = ConfluenceSite.SITE_BASE.substring(0, ConfluenceSite.SITE_BASE.indexOf("/wiki"));
    static final String DRAFTED = "confluence-v2";
    static final String REVIEWED = "confluence-v2-reviewed";
    static final Set<String> DEFAULT_STATUSES = Set.of("current", "archived");
    static final String BASIC = "header Authorization = \"Basic ${basicAuth}\"";
    static final String BEARER = "header Authorization = \"Bearer ${basicAuth}\"";

    @Inject
    TestServer testServer;

    @TempDir
    Path secretsDir;

    @BeforeEach
    void reset() {
        ConfluenceSources.reset();
        ConfluenceSources.clock().stand(EIGHT);
    }

    // the draft from the document, the collector's full harvest, then the draft as drafted and as reviewed, each into
    // a topic of its own on the same site
    @Test
    @Timeout(120)
    void theDraftGetsTheFeedsShapeAndTheCommentsNameTheRest() throws Exception {
        String draft = reviewedLogin(Drafts.draft(openapi(), document(), List.of("/pages"), "CONFLUENCE-V2", null)
                .text());
        assertTrue(draft.contains("    start link = \"/wiki/api/v2/pages?limit=250\"\n"), draft);
        assertTrue(draft.contains("    items jq '.results[]' key jq '(.id | tostring) + \"@\" + (.version.number //"
                + " \"deleted\" | tostring)' {\n"), draft);
        assertTrue(draft.contains("    next link = jq '._links.next'\n"), draft);
        Map<String, String> configuration = configuration();
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
            List<String> collected = pages(positions(contentStore, Harvest.TOPIC));
            assertEquals(12, collected.size(), collected.toString());

            ConfluenceSources.confluence().reset();
            run(draft, configuration, contentStore);
            List<String> drafted = positions(contentStore, DRAFTED);
            assertEquals(defaultsById(collected), drafted, "the draft lists the default statuses, by id");
            assertFalse(drafted.isEmpty(), "the draft lists pages");
            List<String> requests = ConfluenceSources.confluence().requests();
            assertEquals("GET /wiki/api/v2/pages?limit=250", requests.getFirst());
            assertTrue(requests.stream().skip(1).allMatch(request -> request.startsWith("GET /wiki/api/v2/pages?cursor=")),
                    requests.toString());
            assertTrue(ConfluenceSources.confluence().seen().stream().allMatch(request -> request.status() == 200),
                    "the draft follows _links.next to the last page");

            run(reviewed(draft), configuration, contentStore);
            assertEquals(collected, positions(contentStore, REVIEWED), "reviewed, the draft gives the collector's"
                    + " positions of pages in the same order");
        }
    }

    // a later run after a page is edited: the collector writes the new version from what it carried; the draft asks its
    // last page again and writes nothing, since the page it lists by id first is on its first page
    @Test
    @Timeout(120)
    void aLaterRunOfTheDraftAsksItsLastPageAgain() throws Exception {
        String draft = reviewedLogin(Drafts.draft(openapi(), document(), List.of("/pages"), "CONFLUENCE-V2", null)
                .text());
        Map<String, String> configuration = configuration();
        try (ContentStore contentStore = Harvest.store(configuration)) {
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
            run(draft, configuration, contentStore);
            List<String> first = positions(contentStore, DRAFTED);

            ConfluenceSources.clock().stand(EIGHT.plusSeconds(60));
            ConfluenceSources.site().edit("300001", "Edited after the first run");
            ConfluenceSources.clock().stand(EIGHT.plusSeconds(180));
            List<String> before = positions(contentStore, Harvest.TOPIC);
            Harvest.run(Harvest.OAUTH, configuration, contentStore, Map.of(), null);
            List<String> collectedLater = positions(contentStore, Harvest.TOPIC).subList(before.size(),
                    positions(contentStore, Harvest.TOPIC).size());
            assertEquals(List.of("page/300001/4/current"), pages(collectedLater));

            ConfluenceSources.confluence().reset();
            run(draft, configuration, contentStore);
            assertEquals(first, positions(contentStore, DRAFTED), "the edit on the draft's first page is not seen");
            List<String> requests = ConfluenceSources.confluence().requests();
            assertEquals(1, requests.size(), requests.toString());
            assertTrue(requests.getFirst().startsWith("GET /wiki/api/v2/pages?cursor="), requests.toString());
        }
    }

    // the configuration of the collector's runs, with the site mapped to the simulated gateway's path of the site, and
    // the draft's secret, the scoped token, bound to the site
    private Map<String, String> configuration() throws IOException {
        Path secrets = secretsDir.resolve("draft.secrets");
        Files.writeString(secrets, "confluence-client-secret=" + AtlassianIssuer.CLIENT_SECRET + "\n"
                + "confluence.token=" + ConfluenceSimulator.SCOPED_TOKEN + "\n"
                + "basicAuth=" + ConfluenceSimulator.SCOPED_TOKEN + "\n", StandardCharsets.UTF_8);
        Map<String, String> more = new LinkedHashMap<>();
        more.put("data.collector.http.hostMapping", ConfluenceSources.hostMapping(testServer) + ";" + SITE + "="
                + Simulator.baseURL(testServer, ConfluenceSimulator.NAME) + ConfluenceSimulator.PREFIX
                + ConfluenceSite.CLOUD_ID);
        more.put("data.collector.secrets.property-resource-path", secrets.toString());
        more.put("data.collector.credentials.basicAuth.origins", SITE);
        return Harvest.configuration(testServer, secretsDir, more);
    }

    private static void run(String text, Map<String, String> configuration, ContentStore contentStore) {
        Worker.newBuilder()
                .specification(Specifications.read("draft.dc", text))
                .configuration(configuration)
                .contentStore(contentStore)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .clock(ConfluenceSources.clock())
                .build()
                .run();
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

    private static List<String> positions(ContentStore contentStore, String topic) throws InterruptedException {
        return ConfluenceGoldenRunTest.positions(Harvest.snapshot(contentStore, topic));
    }

    private static ApiDocument document() throws IOException {
        return new ApiDocument("confluence-shaped.json", Files.readAllBytes(shaped()), SITE + "/wiki/api/v2");
    }

    // the reader openapi, as dc finds it among the providers
    private static ApiDocumentReader openapi() {
        return Providers.own(ApiDocumentReader.class).stream().map(ServiceLoader.Provider::get)
                .filter(reader -> reader.name().equals("openapi")).findFirst().orElseThrow();
    }

    // the document the reader's tests keep, with its notice beside it
    private static Path shaped() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            Path file = dir.resolve("plugins/data-collector-draft-openapi/src/test/resources/documents")
                    .resolve("confluence-shaped.json");
            if (Files.isRegularFile(file)) {
                return file;
            }
        }
        throw new IllegalStateException("the document is not found above " + Path.of("").toAbsolutePath());
    }
}
