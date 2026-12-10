package io.descoped.dc.connector.sharepoint;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.connector.sharepoint.graph.Codes;
import io.descoped.dc.connector.sharepoint.simulator.GraphTenant;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.closed.EntraShape;
import io.descoped.dc.test.content.RefusingContentStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.OAuthProvider.Client;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.stream.StreamSnapshot;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.StreamGuarantees;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import javax.inject.Inject;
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
 * {@code graph.microsoft.com}, its files at {@code contoso.sharepoint.com}, and the login at Entra's shape of the
 * scripted issuer, by client secret. What a caller of dc sees: the stream, its golden runs, the requests each host got.
 */
@ExtendWith(TestServerExtension.class)
class SharePointRunTest {

    static final String GRAPH = "https://graph.microsoft.com";
    static final String FILES = "https://contoso.sharepoint.com";
    static final String TOPIC = "sharepoint-" + EntraShape.TENANT;
    static final String CLIENT_ID = "11112222-bbbb-3333-cccc-4444dddd5555";
    static final String CLIENT_SECRET = "sharepoint-pw-7f3a";
    static final Path GOLDEN = Path.of("src/test/resources/golden");

    private static final ObjectMapper JSON = new ObjectMapper();

    @Inject
    TestServer testServer;

    @TempDir
    Path secrets;

    private GraphTenant tenant;

    static String example() {
        try {
            return Files.readString(Path.of("specs/sharepoint.dc"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @BeforeEach
    void layOut() {
        Simulator.oauth().reset();
        EntraShape.apply(Simulator.oauth());
        Simulator.oauth().client(Client.withSecret(CLIENT_ID, CLIENT_SECRET));
        tenant = new GraphTenant(GRAPH + "/v1.0", FILES).pageSize(2).downloadUrls();
        tenant.site("hr", "/sites/hr").subsite("hr", "hr-archive", "/sites/hr/archive")
                .personalSite("adele", "/personal/adele_contoso_com");
        tenant.drive("hr", "hr-docs", "Documents").drive("hr", "hr-policies", "Policies")
                .drive("hr-archive", "archive-docs", "Documents").drive("adele", "adele-docs", "Documents");
        tenant.file("hr-docs", "handbook.txt", "The handbook").folder("hr-docs", "forms")
                .file("hr-docs", "leave.txt", "Leave").file("hr-policies", "travel.txt", "Travel")
                .file("archive-docs", "old.txt", "Old").file("adele-docs", "notes.txt", "Notes");
    }

    private SpecificationCase tenantCase() {
        SpecificationCase engineCase = SpecificationCase.of(testServer).scripted(GRAPH).scripted(FILES)
                .map(EntraShape.hostMapping(testServer))
                .configure("spec.entra.clientId", CLIENT_ID)
                .bindIssuers("sharepoint-client-secret", EntraShape.issuer(EntraShape.TENANT))
                .secrets(secrets, Map.of("sharepoint-client-secret", CLIENT_SECRET))
                .worker(builder -> builder.parameter("tenant", EntraShape.TENANT));
        engineCase.source().script(tenant::answer);
        engineCase.source().answerHeaders(tenant::headers);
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

            List<String> positions = positions(engineCase);
            // the sites sorted by id: the personal site's host sorts before the tenant's, and a subsite is a site
            List<String> sites = positions.stream().filter(position -> position.startsWith("site:")).toList();
            assertEquals(3, sites.size(), positions::toString);
            assertTrue(sites.getFirst().startsWith("site:" + tenant.siteId("adele") + ":"), sites::toString);
            assertEquals(4, positions.stream().filter(position -> position.startsWith("drive:")).count());
            // a drive's items follow its record, the root first, a folder, and each file once
            int record = positions.indexOf(positions.stream()
                    .filter(position -> position.startsWith("drive:" + tenant.driveId("hr-docs") + ":"))
                    .findFirst().orElseThrow());
            String items = "item:" + tenant.driveId("hr-docs") + "/";
            assertEquals(List.of(items + "01ROOT", items + tenant.itemId("hr-docs", "handbook.txt"),
                            items + tenant.itemId("hr-docs", "forms"), items + tenant.itemId("hr-docs", "leave.txt")),
                    positions.subList(record + 2, record + 6).stream()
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
            StreamSnapshot.assertGolden(StreamSnapshot.read(engineCase.store(), TOPIC),
                    GOLDEN.resolve("sharepoint-full.txt"));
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
            engineCase.run(example()).assertCompleted();

            List<String> second = positions(engineCase).subList(first.size(), positions(engineCase).size());
            String hr = "item:" + tenant.driveId("hr-docs") + "/";
            assertTrue(second.contains(hr + tenant.itemId("hr-docs", "leave.txt") + ":deleted:2"), second::toString);
            assertTrue(second.stream().anyMatch(position -> position.startsWith(hr + tenant.itemId("hr-docs",
                    "handbook.txt") + ":") && position.endsWith(",2")), second::toString);
            assertTrue(second.contains("site:" + archive + ":gone:2"), second::toString);
            assertTrue(second.contains("drive:" + archiveDocs + ":gone:2"), second::toString);
            assertTrue(second.stream().anyMatch(position -> position.startsWith("site:" + tenant.siteId("sales"))));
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
            assertEquals(List.of(), restarts(engineCase));

            tenant.file("hr-docs", "handbook.txt", "The handbook, third edition").refuseTimes();
            engineCase.run(example()).assertCompleted();
            List<String> restarted = restarts(engineCase);
            assertEquals(4, restarted.size(), restarted::toString);
            assertTrue(restarted.contains("drive:" + tenant.driveId("hr-docs") + " " + Codes.RESYNC), restarted::toString);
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
            assertEquals(WorkerStatus.FAILED, refused.status());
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
            assertEquals(WorkerStatus.FAILED, refused.status());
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
}
