package io.descoped.dc.connector.sharepoint.tests;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.connector.sharepoint.simulator.EntraIssuer;
import io.descoped.dc.connector.sharepoint.simulator.GraphTenant;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.StreamGuarantees;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The example specification ({@code specs/sharepoint.dc}) run on dc's engine against a simulated tenant: Graph at
 * {@code graph.microsoft.com}, its files at {@code contoso.sharepoint.com}, and the login at the tenant's Entra ID
 * ({@link EntraIssuer}), by client secret, all answered by the case's scripted source. What a caller of dc sees: the stream, its golden runs, the requests each host got.
 */
class SharePointRunTest {

    static final String GRAPH = "https://graph.microsoft.com";
    static final String FILES = "https://contoso.sharepoint.com";
    // a tenant's id, as Microsoft's documentation writes one
    static final String TENANT = "aaaabbbb-0000-cccc-1111-dddd2222eeee";
    static final String TOPIC = "sharepoint-" + TENANT;
    static final String CLIENT_ID = "11112222-bbbb-3333-cccc-4444dddd5555";
    static final String CLIENT_SECRET = "sharepoint-pw-7f3a";
    static final Path GOLDEN = Path.of("src/test/resources/golden");

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path secrets;

    private GraphTenant tenant;
    private EntraIssuer entra;
    private final TestKey restKey = TestKey.ec();

    // the example, with the key of a test where it names a certificate bundle: the test kit makes keys, not certificates,
    // and dc signs the assertion the same way, which the simulated Entra takes as the proof Microsoft requires
    static String example() {
        try {
            return Files.readString(Path.of("specs/sharepoint.dc")).replace(
                    "client certificate \"sharepoint-certificate\"", "client key \"sharepoint-key\"");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @BeforeEach
    void layOut() {
        // the app has a secret, for Graph, and a key for SharePoint's REST API, which takes nothing else
        entra = new EntraIssuer(TENANT).client(CLIENT_ID, CLIENT_SECRET).clientKey(CLIENT_ID, restKey.publicKey())
                .tokenEndpointAudience().sharePoint(FILES);
        tenant = new GraphTenant(GRAPH + "/v1.0", FILES).pageSize(2).downloadUrls().graphTokens(entra::graphToken)
                .restTokens(entra::sharePointToken);
        tenant.site("hr", "/sites/hr").subsite("hr", "hr-archive", "/sites/hr/archive")
                .personalSite("adele", "/personal/adele_contoso_com");
        tenant.drive("hr", "hr-docs", "Documents").drive("hr", "hr-policies", "Policies")
                .drive("hr-archive", "archive-docs", "Documents").drive("adele", "adele-docs", "Documents");
        tenant.file("hr-docs", "handbook.txt", "The handbook").folder("hr-docs", "forms")
                .file("hr-docs", "leave.txt", "Leave").file("hr-policies", "travel.txt", "Travel")
                .file("archive-docs", "old.txt", "Old").file("adele-docs", "notes.txt", "Notes");
        tenant.list("hr", "hr-news", "Announcements").listItem("hr-news", "welcome", "Welcome")
                .listItem("hr-news", "party", "Summer party").listItem("hr-news", "lunch", "Lunch");
        tenant.page("hr", "Home", "<h1>Human resources</h1>").page("hr", "Benefits", "<p>Our benefits</p>");
    }

    private SpecificationCase tenantCase() {
        SpecificationCase engineCase = SpecificationCase.open().scripted(GRAPH).scripted(FILES)
                .scripted(EntraIssuer.HOST)
                .configure("spec.entra.clientId", CLIENT_ID)
                .bindIssuers("sharepoint-client-secret", entra.issuer())
                .bindIssuers("sharepoint-key", entra.issuer())
                .secrets(secrets, Map.of("sharepoint-client-secret", CLIENT_SECRET, "sharepoint-key", restKey.pem()))
                .parameter("tenant", TENANT);
        // one source answers the three hosts: the issuer's paths start with the tenant's id or /.well-known
        engineCase.source().script(request -> entra.serves(request) ? entra.answer(request) : tenant.answer(request));
        engineCase.source().answerHeaders(request -> entra.serves(request) ? entra.headers(request)
                : tenant.headers());
        return engineCase;
    }

    private static List<String> positions(SpecificationCase engineCase) throws InterruptedException {
        return engineCase.positions(TOPIC);
    }

    // the lines of the requests a scripted origin got, by the path that only it serves
    private static List<ScriptedSource.Received> downloads(SpecificationCase engineCase) {
        return engineCase.source().requests().stream()
                .filter(request -> request.path().equals(GraphTenant.DOWNLOAD)).toList();
    }

    @Test
    void theExampleWalksEverySiteAndDriveAndStoresEachFile() throws InterruptedException {
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(example()).assertCompleted();
            // the app logged in once, by its secret, and Entra refused nothing
            assertEquals(1, entra.issued());
            assertEquals(List.of(), entra.refusals());

            List<String> positions = positions(engineCase);
            // the sites sorted by id: the personal site's host sorts before the tenant's, and a subsite is a site
            List<String> sites = positions.stream().filter(position -> position.startsWith("site:")).toList();
            assertEquals(3, sites.size(), positions::toString);
            assertTrue(sites.getFirst().startsWith("site:" + tenant.siteId("adele") + ":"), sites::toString);
            assertEquals(4, positions.stream().filter(position -> position.startsWith("drive:")).count());
            // a drive's items follow the records of its site's drives and lists, the root first, a folder, and
            // each file once
            int at = positions.indexOf(positions.stream()
                    .filter(position -> position.startsWith("drive:" + tenant.driveId("hr-docs") + ":"))
                    .findFirst().orElseThrow());
            String items = "item:" + tenant.driveId("hr-docs") + "/";
            assertEquals(List.of(items + "01ROOT", items + tenant.itemId("hr-docs", "handbook.txt"),
                            items + tenant.itemId("hr-docs", "forms"), items + tenant.itemId("hr-docs", "leave.txt")),
                    positions.subList(at + 3, at + 7).stream()
                            .map(position -> position.substring(0, position.lastIndexOf(':'))).toList(),
                    positions::toString);

            // the Bearer went to Graph only: the file host got every download without it, by Graph's redirect
            assertEquals(5, downloads(engineCase).size());
            downloads(engineCase).forEach(download -> assertNull(download.header("Authorization")));
            engineCase.source().requests().stream().filter(request -> request.path().startsWith("/v1.0/"))
                    .forEach(request -> assertTrue(String.valueOf(request.header("Authorization"))
                            .startsWith("Bearer "), request::line));

            for (Message message : engineCase.messages(TOPIC)) {
                String all = message.contents().values().stream()
                        .map(bytes -> new String(bytes, StandardCharsets.UTF_8)).reduce("", String::concat);
                // a pre-authenticated URL is a credential: not in an item, not in a manifest
                assertFalse(all.contains("tempauth") || all.contains("downloadUrl"), message.position());
                if (message.contents().containsKey("content")) {
                    assertTrue(all.contains("\"final-url\":\"" + FILES + "/****\""), all);
                }
            }
            // the site's list, after its drives, each item with its fields; the document libraries and the pages'
            // library are no lists of their own
            String news = "listitem:" + tenant.siteId("hr") + "/" + tenant.listId("hr-news") + "/";
            assertEquals(3, positions.stream().filter(position -> position.startsWith(news)).count());
            assertEquals(1, positions.stream().filter(position -> position.startsWith("list:")).count(),
                    positions::toString);
            assertTrue(positions.indexOf(positions.stream().filter(position -> position.startsWith(news)).findFirst()
                    .orElseThrow()) > positions.indexOf(positions.stream().filter(position -> position.startsWith(
                    "item:" + tenant.driveId("hr-policies"))).reduce((first, last) -> last).orElseThrow()));
            Message welcome = engineCase.messages(TOPIC).stream().filter(message -> message.position()
                    .startsWith(news + tenant.listItemId("hr-news", "welcome") + ":")).findFirst().orElseThrow();
            assertEquals("Welcome", json(welcome.contents().get("listitem")).path("fields").path("Title").asText());
            // the site's pages, by name, each with its canvas layout
            String pages = "page:" + tenant.siteId("hr") + "/";
            List<Message> written = engineCase.messages(TOPIC).stream()
                    .filter(message -> message.position().startsWith(pages)).toList();
            assertEquals(List.of(pages + tenant.pageId("hr", "Benefits"), pages + tenant.pageId("hr", "Home")),
                    written.stream().map(message -> message.position().substring(0,
                            message.position().lastIndexOf(':'))).toList());
            assertEquals("<p>Our benefits</p>", json(written.getFirst().contents().get("page")).path("canvasLayout")
                    .path("horizontalSections").get(0).path("columns").get(0).path("webparts").get(0)
                    .path("innerHtml").asText());
            StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC),
                    GOLDEN.resolve("sharepoint-full.txt"));
        }
    }

    @Test
    void aRunStoppedAnywhereAndResumedWritesTheFullRun() throws InterruptedException {
        List<Message> reference;
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(example()).assertCompleted();
            reference = engineCase.messages(TOPIC);
        }
        // a stop at a site's record, a drive's item, a list's item and a page: each resumed gives the full run
        for (String kind : List.of("site:", "drive:", "item:", "list:", "listitem:", "page:")) {
            List<String> ofKind = reference.stream().map(Message::position)
                    .filter(position -> position.startsWith(kind)).toList();
            String stop = ofKind.get(Math.min(1, ofKind.size() - 1));
            layOut();
            try (SpecificationCase engineCase = tenantCase()) {
                Ending refused = engineCase.run(example(), RefusingContentStore.refusingFrom(engineCase.store(),
                        TOPIC, stop));
                assertTrue(refused.isFailed(), stop);
                List<Message> interrupted = engineCase.messages(TOPIC);
                engineCase.run(example()).assertCompleted();
                assertEquals(List.of(), StreamGuarantees.broken(reference, interrupted,
                        engineCase.messages(TOPIC)), stop);
                StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC),
                        GOLDEN.resolve("sharepoint-full.txt"));
            }
        }
    }

    @Test
    void aSecondPassWritesWhatChangedSinceTheDeltaLinks() throws InterruptedException {
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(example()).assertCompleted();
            List<String> first = positions(engineCase);
            String archive = tenant.siteId("hr-archive");
            String archiveDocs = tenant.driveId("archive-docs");

            tenant.file("hr-docs", "handbook.txt", "The handbook, second edition").delete("hr-docs", "leave.txt")
                    .file("hr-policies", "remote.txt", "Remote work").removeSite("hr-archive")
                    .site("sales", "/sites/sales").drive("sales", "sales-docs", "Documents")
                    .file("sales-docs", "deals.txt", "Deals");
            tenant.listItem("hr-news", "welcome", "Welcome, all").deleteListItem("hr-news", "party")
                    .page("hr", "Benefits", "<p>Our new benefits</p>");
            String home = tenant.pageId("hr", "Home");
            tenant.removePage("hr", "Home");
            engineCase.run(example()).assertCompleted();

            List<String> second = positions(engineCase).subList(first.size(), positions(engineCase).size());
            String hr = "item:" + tenant.driveId("hr-docs") + "/";
            assertTrue(second.contains(hr + tenant.itemId("hr-docs", "leave.txt") + ":deleted:2"), second::toString);
            assertTrue(second.stream().anyMatch(position -> position.startsWith(hr + tenant.itemId("hr-docs",
                    "handbook.txt") + ":") && position.endsWith(",2")), second::toString);
            assertTrue(second.contains("site:" + archive + ":gone:2"), second::toString);
            assertTrue(second.contains("drive:" + archiveDocs + ":gone:2"), second::toString);
            assertTrue(second.stream().anyMatch(position -> position.startsWith("site:" + tenant.siteId("sales"))));
            String news = "listitem:" + tenant.siteId("hr") + "/" + tenant.listId("hr-news") + "/";
            assertEquals(List.of(news + tenant.listItemId("hr-news", "welcome"),
                            news + tenant.listItemId("hr-news", "party") + ":deleted:2"),
                    second.stream().filter(position -> position.startsWith(news))
                            .map(position -> position.endsWith(":deleted:2") ? position
                                    : position.substring(0, position.lastIndexOf(':'))).toList());
            String pages = "page:" + tenant.siteId("hr") + "/";
            assertEquals(List.of(pages + tenant.pageId("hr", "Benefits"), pages + home + ":gone:2"),
                    second.stream().filter(position -> position.startsWith(pages))
                            .map(position -> position.endsWith(":gone:2") ? position
                                    : position.substring(0, position.lastIndexOf(':'))).toList());
            for (String position : second) {
                assertFalse(first.contains(position), position);
            }
            StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC),
                    GOLDEN.resolve("sharepoint-changed.txt"));

            // a pass with nothing changed writes nothing
            int written = positions(engineCase).size();
            engineCase.run(example()).assertCompleted();
            assertEquals(written, positions(engineCase).size());
        }
    }

    @Test
    void aForgottenDeltaLinkIsAskedFromATimeThenTheDriveIsListedAgain() throws InterruptedException {
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(example()).assertCompleted();
            tenant.file("hr-docs", "handbook.txt", "The handbook, second edition").forgetDeltaLinks();
            int before = engineCase.source().requests().size();
            engineCase.run(example()).assertCompleted();
            // each drive asked its changes from ten minutes before its pass began: no part listed again
            List<String> times = engineCase.source().requests().stream().skip(before)
                    .map(ScriptedSource.Received::target)
                    .filter(target -> target.matches("/v1\\.0/drives/[^/]+/root/delta\\?token=\\d{4}-.*")).toList();
            assertEquals(4, times.size(), times::toString);
            String news = "list:" + tenant.siteId("hr") + "/" + tenant.listId("hr-news");
            assertEquals(List.of(news + " " + Codes.RESYNC), restarts(engineCase));

            tenant.file("hr-docs", "handbook.txt", "The handbook, third edition").refuseTimes();
            engineCase.run(example()).assertCompleted();
            List<String> restarted = restarts(engineCase);
            assertEquals(6, restarted.size(), restarted::toString);
            assertTrue(restarted.contains("drive:" + tenant.driveId("hr-docs") + " " + Codes.RESYNC), restarted::toString);
        }
    }

    @Test
    void aResyncListsEachDriveAndListAgainAfterItsRestart() throws InterruptedException {
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(example()).assertCompleted();
            int first = positions(engineCase).size();
            tenant.file("hr-docs", "leave.txt", "Leave, longer").listItem("hr-news", "lunch", "Lunch at noon")
                    .forgetDeltaLinks().refuseTimes();
            engineCase.run(example()).assertCompleted();
            // every drive and the list started over: each lists every item again, after its restart
            List<String> restarted = restarts(engineCase);
            assertEquals(5, restarted.size(), restarted::toString);
            List<String> second = positions(engineCase).subList(first, positions(engineCase).size());
            assertTrue(second.stream().anyMatch(position -> position.startsWith("item:" + tenant.driveId("hr-docs")
                    + "/" + tenant.itemId("hr-docs", "leave.txt") + ":") && position.endsWith(",2")), second::toString);
            StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC),
                    GOLDEN.resolve("sharepoint-resynced.txt"));
        }
    }

    @Test
    void versionsAllStoresEachPreviousVersionOnceAcrossPasses() throws InterruptedException {
        tenant.file("hr-docs", "handbook.txt", "The handbook, second edition");
        String versions = example().replace("versions latest", "versions all");
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(versions).assertCompleted();
            Message handbook = latest(engineCase, "handbook.txt");
            // the first pass lists the drive from its start: every previous version
            assertEquals(List.of("2.0", "1.0"), ids(handbook.contents().get("versions")));
            // Graph gives each version a pre-authenticated URL, a credential: the stored list holds none
            assertTrue(engineCase.source().requests().stream().anyMatch(request -> request.path()
                    .endsWith("/versions")));
            assertFalse(handbook.text("versions").contains("downloadUrl"), handbook.text("versions"));
            assertFalse(handbook.text("versions").contains("tempauth"), handbook.text("versions"));
            assertEquals("The handbook", handbook.text("version/1.0"));
            assertFalse(handbook.contents().containsKey("version/2.0"));
            assertEquals("The handbook, second edition", handbook.text("content"));

            // two edits between passes: the version between them is new to the next pass, the ones before are not
            tenant.file("hr-docs", "handbook.txt", "The handbook, third edition")
                    .file("hr-docs", "handbook.txt", "The handbook, fourth edition");
            engineCase.run(versions).assertCompleted();
            handbook = latest(engineCase, "handbook.txt");
            assertEquals(List.of("4.0", "3.0", "2.0", "1.0"), ids(handbook.contents().get("versions")));
            assertEquals(List.of("content", "item", "manifest.json", "version/3.0", "versions"),
                    handbook.contents().keySet().stream().sorted().toList());
            assertEquals("The handbook, third edition", handbook.text("version/3.0"));
        }
    }

    @Test
    void versionsAllWithFilesNoneStoresEachFilesListOfVersionsAndNoDocument() throws InterruptedException {
        tenant.file("hr-docs", "handbook.txt", "The handbook, second edition");
        String text = example().replace("versions latest", "versions all").replace("files up to 2048 MB",
                "files none");
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(text).assertCompleted();
            Message handbook = latest(engineCase, "handbook.txt");
            assertEquals(List.of("item", "manifest.json", "versions"),
                    handbook.contents().keySet().stream().sorted().toList());
            assertEquals(List.of("2.0", "1.0"), ids(handbook.contents().get("versions")));
            assertEquals(List.of(), downloads(engineCase));
        }
    }

    @Test
    void aTextThatReadsLessWritesUnreadForWhatGraphStillGivesAndGoneOnlyForWhatItNoLongerDoes()
            throws InterruptedException {
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(example()).assertCompleted();
            int first = positions(engineCase).size();
            // the text reads one site, its Documents, no list and no page; the archive, a subsite of hr, is read
            String adeleDocs = tenant.driveId("adele-docs");
            tenant.removeSite("adele");
            String narrower = example().replace("sites all", "sites \"https://contoso.sharepoint.com/sites/hr\"")
                    .replace("drives all", "drives Documents").replace("lists all", "lists none")
                    .replace("site-pages all", "site-pages none");
            engineCase.run(narrower).assertCompleted();
            List<String> second = positions(engineCase);
            second = second.subList(first, second.size());
            String hr = tenant.siteId("hr");
            assertEquals(List.of("drive:" + tenant.driveId("hr-policies") + ":unread:2",
                            "list:" + hr + "/" + tenant.listId("hr-news") + ":unread:2",
                            // the archive's pages were read, though it has none: no longer
                            "pages:" + tenant.siteId("hr-archive") + ":unread:2",
                            "pages:" + hr + ":unread:2"),
                    second.stream().filter(position -> position.contains(":unread:")).sorted().toList());
            // adele's site is gone from Graph: gone, with its drive
            assertTrue(second.stream().anyMatch(position -> position.endsWith(":gone:2")
                    && position.startsWith("site:")), second::toString);
            assertTrue(second.contains("drive:" + adeleDocs + ":gone:2"), second::toString);
            assertEquals(2, second.stream().filter(position -> position.contains(":gone:")).count(),
                    second::toString);

            // a site the text stops reading, which Graph still gives, is unread, its drive too
            tenant.site("sales", "/sites/sales").drive("sales", "sales-docs", "Documents");
            String withSales = narrower.replace("sites \"https://contoso.sharepoint.com/sites/hr\"",
                    "sites \"https://contoso.sharepoint.com/sites/hr\", \"https://contoso.sharepoint.com/sites/sales\"");
            engineCase.run(withSales).assertCompleted();
            int third = positions(engineCase).size();
            engineCase.run(narrower).assertCompleted();
            List<String> fourth = positions(engineCase);
            fourth = fourth.subList(third, fourth.size());
            assertEquals(List.of("drive:" + tenant.driveId("sales-docs") + ":unread:4",
                            "site:" + tenant.siteId("sales") + ":unread:4"),
                    fourth.stream().filter(position -> position.contains(":unread:") || position.contains(":gone:"))
                            .sorted().toList());
        }
    }

    @Test
    void aPageGraphListsAndAnswers404ForIsAskedForAgainInTheNextPass() throws InterruptedException {
        tenant.pageMissing("hr", "Benefits", true);
        String benefits = "page:" + tenant.siteId("hr") + "/" + tenant.pageId("hr", "Benefits") + ":";
        String home = "page:" + tenant.siteId("hr") + "/" + tenant.pageId("hr", "Home") + ":";
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(example()).assertCompleted();
            Message missing = engineCase.messages(TOPIC).stream()
                    .filter(message -> message.position().startsWith(benefits)).findFirst().orElseThrow();
            assertEquals("{}", missing.text("page-gone"));
            assertFalse(missing.contents().containsKey("page"));
            int first = engineCase.messages(TOPIC).size();

            // the page answers again, its eTag unchanged: the next pass asks for it again, and not for Home
            tenant.pageMissing("hr", "Benefits", false);
            engineCase.run(example()).assertCompleted();
            List<Message> second = engineCase.messages(TOPIC);
            second = second.subList(first, second.size());
            List<Message> pages = second.stream().filter(message -> message.position().startsWith("page:")).toList();
            assertEquals(1, pages.size(), pages::toString);
            assertTrue(pages.getFirst().position().startsWith(benefits));
            assertEquals("<p>Our benefits</p>", json(pages.getFirst().contents().get("page")).path("canvasLayout")
                    .path("horizontalSections").get(0).path("columns").get(0).path("webparts").get(0)
                    .path("innerHtml").asText());
            assertTrue(second.stream().noneMatch(message -> message.position().startsWith(home)));
        }
    }

    // the last message of a file of hr-docs
    private Message latest(SpecificationCase engineCase, String file) throws InterruptedException {
        String prefix = "item:" + tenant.driveId("hr-docs") + "/" + tenant.itemId("hr-docs", file) + ":";
        return engineCase.messages(TOPIC).stream().filter(message -> message.position().startsWith(prefix))
                .reduce((first, last) -> last).orElseThrow();
    }

    private static List<String> ids(byte[] versions) {
        List<String> ids = new ArrayList<>();
        json(versions).path("value").forEach(version -> ids.add(version.path("id").asText()));
        return ids;
    }

    @Test
    void theTextNamesTheListsAndLeavesOutThePages() throws InterruptedException {
        tenant.list("hr", "hr-tasks", "Team Tasks").listItem("hr-tasks", "plan", "Plan the year");
        String named = example().replace("lists all", "lists \"Team Tasks\"")
                .replace("site-pages all", "site-pages none");
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(named).assertCompleted();
            List<String> positions = positions(engineCase);
            assertEquals(List.of("list:" + tenant.siteId("hr") + "/" + tenant.listId("hr-tasks")),
                    positions.stream().filter(position -> position.startsWith("list:"))
                            .map(position -> position.substring(0, position.lastIndexOf(':'))).toList());
            assertEquals(1, positions.stream().filter(position -> position.startsWith("listitem:")).count());
            assertTrue(positions.stream().noneMatch(position -> position.startsWith("page:")), positions::toString);
            assertTrue(engineCase.source().requests().stream().noneMatch(request -> request.path()
                    .contains("/pages/")));
        }
    }

    // each part a walk record says its source started over, with the code
    private static List<String> restarts(SpecificationCase engineCase) throws InterruptedException {
        List<String> restarts = new ArrayList<>();
        for (Message message : engineCase.messages(TOPIC + "-pages")) {
            JsonNode mark = json(message.contents().get("mark"));
            for (JsonNode restart : mark.path("restarts")) {
                restarts.add(restart.path("part").asText() + " " + restart.path("code").asText());
            }
        }
        return restarts;
    }

    private static JsonNode json(byte[] bytes) {
        try {
            return JSON.readTree(bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void anItemGraphGivesAgainOnALaterPageIsWrittenOnceAlsoWhenTheRunStopsBetween() throws InterruptedException {
        tenant.again("hr-docs", "handbook.txt");
        String handbook = "item:" + tenant.driveId("hr-docs") + "/" + tenant.itemId("hr-docs", "handbook.txt") + ":";
        String forms = "item:" + tenant.driveId("hr-docs") + "/" + tenant.itemId("hr-docs", "forms") + ":";
        List<Message> reference;
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(example()).assertCompleted();
            reference = engineCase.messages(TOPIC);
            List<String> positions = positions(engineCase);
            assertEquals(1, positions.stream().filter(position -> position.startsWith(handbook)).count(),
                    positions::toString);
            // the second time, its file is not downloaded again
            assertEquals(5, downloads(engineCase).size());
        }
        // the handbook's first page is committed, and the run stops at the page that gives it again
        String stop = reference.stream().map(Message::position).filter(position -> position.startsWith(forms))
                .findFirst().orElseThrow();
        try (SpecificationCase engineCase = tenantCase()) {
            Ending refused = engineCase.run(example(), RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    stop));
            assertTrue(refused.isFailed(), refused::toString);
            List<Message> interrupted = engineCase.messages(TOPIC);
            assertTrue(interrupted.stream().anyMatch(message -> message.position().startsWith(handbook)));
            engineCase.run(example()).assertCompleted();
            assertEquals(List.of(), StreamGuarantees.broken(reference, interrupted, engineCase.messages(TOPIC)));
        }
    }

    @Test
    void anAppGrantedSelectedSitesReadsTheSitesTheTextLists() throws InterruptedException {
        tenant.sitesSelected();
        try (SpecificationCase engineCase = tenantCase()) {
            Ending refused = engineCase.run(example());
            refused.assertFailed(Codes.SITES_ALL_REFUSED);
            assertEquals(List.of(), positions(engineCase));
        }
        String listed = example().replace("sites all", "sites \"https://contoso.sharepoint.com/sites/hr\"")
                .replace("drives all", "drives Policies");
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(listed).assertCompleted();
            List<String> positions = positions(engineCase);
            // the site, its subsite, and the one drive of each by that name: none of the subsite's
            assertEquals(2, positions.stream().filter(position -> position.startsWith("site:")).count());
            assertEquals(List.of("drive:" + tenant.driveId("hr-policies")), positions.stream()
                    .filter(position -> position.startsWith("drive:"))
                    .map(position -> position.substring(0, position.lastIndexOf(':'))).toList());
        }
        String missing = example().replace("sites all", "sites \"https://contoso.sharepoint.com/sites/none\"");
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.run(missing).assertFailed(Codes.SITE_NOT_FOUND);
        }
    }

    @Test
    void aRunStoppedAmongTheFirstPartsOfAFileGoesOnWithThemInTheNextRun() throws InterruptedException {
        String large = "0123456789".repeat(1000);
        tenant.file("hr-docs", "large.bin", large);
        String text = example().replace("files up to 2048 MB", "files up to 2 MB");
        List<Message> reference;
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.configure("data.collector.http.max-body-bytes", "4096");
            engineCase.run(text).assertCompleted();
            reference = engineCase.messages(TOPIC);
        }
        String position = reference.stream().map(Message::position)
                .filter(each -> each.contains(tenant.itemId("hr-docs", "large.bin") + ":")).findFirst().orElseThrow();
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.configure("data.collector.http.max-body-bytes", "4096");
            Ending refused = engineCase.run(text, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    position + "/part/1"));
            assertTrue(refused.isFailed(), refused::toString);
            List<Message> interrupted = engineCase.messages(TOPIC);
            assertTrue(interrupted.stream().anyMatch(message -> message.position().equals(position)));
            // the next run downloads the file again, and asks for its parts again: the first is not written twice
            engineCase.run(text).assertCompleted();
            List<Message> resumed = engineCase.messages(TOPIC);
            assertEquals(List.of(), StreamGuarantees.broken(reference, interrupted, resumed));
            assertEquals(large, String.join("", resumed.stream()
                    .filter(message -> message.position().startsWith(position))
                    .map(message -> message.text("content")).toList()));
        }
    }

    @Test
    void aSiteGivenAtRunTimeThatIsNoSiteFailsTheRunWithoutItsValue() throws InterruptedException {
        for (String site : List.of("http://contoso.sharepoint.com/sites/hr", "https:///sites/hr",
                "https://contoso.sharepoint.com/sites/hr?secret=1", "not a url at all")) {
            String text = example().replace("sites all", "sites \"${site}\"")
                    .replace("  parameter tenant", "  parameter site = \"" + site + "\"\n  parameter tenant");
            try (SpecificationCase engineCase = tenantCase()) {
                Ending ending = engineCase.run(text).assertFailed(Codes.NOT_A_SITE);
                assertTrue(ending.causes().stream().noneMatch(cause -> cause.contains(site)), () -> ending.causes().toString());
                assertTrue(engineCase.source().requests().stream().noneMatch(request -> request.path()
                        .startsWith("/v1.0/sites/")), site);
            }
        }
    }

    @Test
    void aFileLargerThanAMessageIsStoredInPartsAndOneAboveTheMostGetsARecord() throws InterruptedException {
        String large = "0123456789".repeat(1000);
        tenant.file("hr-docs", "large.bin", large).file("hr-docs", "huge.bin", "x".repeat(3 << 20));
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.configure("data.collector.http.max-body-bytes", "4096");
            engineCase.run(example().replace("files up to 2048 MB", "files up to 2 MB")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            String position = messages.stream().map(Message::position)
                    .filter(each -> each.contains(tenant.itemId("hr-docs", "large.bin") + ":")).findFirst()
                    .orElseThrow();
            List<Message> parts = messages.stream().filter(message -> message.position().startsWith(position))
                    .toList();
            assertEquals(List.of(position, position + "/part/1", position + "/part/2"),
                    parts.stream().map(Message::position).toList());
            assertEquals(large, String.join("", parts.stream().map(message -> message.text("content")).toList()));
            Message huge = messages.stream().filter(message -> message.position()
                    .contains(tenant.itemId("hr-docs", "huge.bin") + ":")).findFirst().orElseThrow();
            assertEquals("{\"size\":3145728,\"most\":2097152}", huge.text("content-skipped"));
            assertFalse(huge.contents().containsKey("content"));
        }
    }

    @Test
    void aPreviousVersionLargerThanAMessageIsStoredInPartsAsAFileIs() throws InterruptedException {
        String large = "0123456789".repeat(1000);
        tenant.file("hr-docs", "large.bin", large).file("hr-docs", "large.bin", "small now")
                .file("hr-docs", "large.bin", "smaller");
        try (SpecificationCase engineCase = tenantCase()) {
            engineCase.configure("data.collector.http.max-body-bytes", "4096");
            engineCase.run(example().replace("versions latest", "versions all"))
                    .assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            String position = messages.stream().map(Message::position)
                    .filter(each -> each.contains(tenant.itemId("hr-docs", "large.bin") + ":")).findFirst()
                    .orElseThrow();
            List<Message> parts = messages.stream().filter(message -> message.position().startsWith(position))
                    .toList();
            // the first part with the item, the next ones at places of their own, right after it
            assertEquals(List.of(position, position + "/version/1.0/part/1", position + "/version/1.0/part/2"),
                    parts.stream().map(Message::position).toList());
            assertEquals(large, String.join("", parts.stream().map(message -> message.text("version/1.0")).toList()));
            assertEquals("{\"size\":10000,\"parts\":3}", parts.getFirst().text("version-parts/1.0"));
            assertEquals("small now", parts.getFirst().text("version/2.0"));
            assertEquals("smaller", parts.getFirst().text("content"));
            int at = messages.indexOf(parts.getFirst());
            assertEquals(parts, messages.subList(at, at + 3));
        }
    }
}
