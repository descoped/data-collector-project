package io.descoped.dc.connector.sharepoint.tests;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.simulator.entra.EntraIssuer;
import io.descoped.dc.simulator.graph.GraphTenant;
import io.descoped.dc.simulator.graph.GraphTenant.Grant;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.StreamGuarantees;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.key.TestKey;
import io.descoped.dc.testkit.simulator.ScriptedSource;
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
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code site-permissions} of {@code sharepoint 1}: who has access to a site, a list and a list item, as SharePoint's
 * REST API gives their role assignments, with a login of its own whose token is for the tenant's SharePoint host, against
 * the simulated tenant and its Entra ID. A text that does not ask reads none of it.
 */
class SharePointSitePermissionsTest {

    static final String GRAPH = "https://graph.microsoft.com";
    static final String FILES = "https://contoso.sharepoint.com";
    static final String TENANT = "aaaabbbb-0000-cccc-1111-dddd2222eeee";
    static final String TOPIC = "sharepoint-" + TENANT;
    static final String CLIENT_ID = "11112222-bbbb-3333-cccc-4444dddd5555";
    static final String CLIENT_SECRET = "sharepoint-pw-7f3a";

    private static final ObjectMapper JSON = new ObjectMapper();

    @TempDir
    Path secrets;

    private GraphTenant tenant;
    private EntraIssuer entra;
    private final TestKey key = TestKey.rsa();

    @BeforeEach
    void layOut() {
        // the app has a secret, for Graph, and a key for SharePoint's REST API, which takes nothing else
        entra = new EntraIssuer(TENANT).client(CLIENT_ID, CLIENT_SECRET).clientKey(CLIENT_ID, key.publicKey())
                .sharePoint(FILES);
        tenant = new GraphTenant(GRAPH + "/v1.0", FILES).pageSize(5).restPageSize(2).graphTokens(entra::graphToken)
                .restTokens(entra::sharePointToken);
        tenant.site("hr", "/sites/hr").subsite("hr", "hr-archive", "/sites/hr/archive")
                .personalSite("adele", "/personal/adele_contoso_com");
        tenant.list("hr", "hr-news", "Announcements").listItem("hr-news", "welcome", "Welcome")
                .listItem("hr-news", "party", "Summer party").listItem("hr-news", "lunch", "Lunch")
                .list("hr", "hr-tasks", "Tasks").listItem("hr-tasks", "t1", "A task");
        // who has access: the site's three, which a page of two does not hold; a list of its own, and two items
        tenant.siteAccess("hr", Grant.group("HR Owners", "Full Control"), Grant.user("adele", "Read"),
                Grant.user("megan", "Edit"));
        tenant.listAccess("hr-news", Grant.group("HR Owners", "Full Control"), Grant.user("lee", "Read"));
        tenant.itemAccess("hr-news", "welcome", Grant.user("adele", "Read"))
                .itemAccess("hr-news", "party", Grant.user("lee", "Edit"), Grant.group("HR Members", "Read"));
    }

    // the example with what it keeps commented out for site-permissions (the login and the host's limits) written, the
    // key of a test where it names a certificate bundle (the test kit makes keys, not certificates), and what the walk
    // reads of the tenant cut to its sites and lists. The tenant's host keeps its limits with a budget of a minute a
    // hundred times the example's: dc spends a budget evenly, and 250 units a minute at 2 a request is two requests a
    // second, which made each run of the scan wait seconds for its units, and this test makes some forty runs. What
    // a budget does is the limiter's tests' (data-collector-core), not this one's.
    private static String text(String level, String login) {
        try {
            String text = Files.readString(Path.of("specs/sharepoint.dc")).replace("//~ ", "")
                    .replace("budget 250 per 1m", "budget 25000 per 1m")
                    .replace("client certificate \"sharepoint-certificate\"", "client key \"sharepoint-key\"")
                    .replace("drives all", "drives none").replace("site-pages all", "site-pages none")
                    .replace("files up to 2048 MB", "files none");
            return level.equals("none") ? text : text.replace("site-permissions none", "site-permissions " + level
                    + " with auth " + login);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String text(String level) {
        return text(level, "sharepoint-rest");
    }

    private static String keeping(String level) {
        String line = "    site-permissions " + level + " with auth sharepoint-rest";
        return text(level).replace(line, line + "\n    links keep-urls");
    }

    private SpecificationCase engineCase() {
        return SpecificationCase.open().serve(entra, tenant)
                .configure("data.collector.settings.entra.clientId", CLIENT_ID)
                .bindIssuers("sharepoint-client-secret", entra.issuer())
                .bindIssuers("sharepoint-key", entra.issuer())
                .secrets(secrets, Map.of("sharepoint-client-secret", CLIENT_SECRET, "sharepoint-key", key.pem()))
                .parameter("tenant", TENANT);
    }

    // the positions of documents and records of role assignments, a document's hash left out, sorted
    private static List<String> access(List<Message> messages) {
        return messages.stream().map(Message::position).filter(position -> position.contains("/permissions:"))
                .map(position -> position.replaceAll(":[0-9a-f]{16}$", ":*")).sorted().toList();
    }

    private static List<Message> since(List<Message> messages, int earlier) {
        return messages.subList(Math.min(earlier, messages.size()), messages.size());
    }

    private String site(String key) {
        return "site:" + tenant.siteId(key) + "/permissions:";
    }

    private String list(String site, String list) {
        return "list:" + tenant.siteId(site) + "/" + tenant.listId(list) + "/permissions:";
    }

    private String item(String list, String item) {
        return "listitem:" + tenant.siteId("hr") + "/" + tenant.listId(list) + "/" + tenant.listItemId(list, item)
                + "/permissions:";
    }

    private List<ScriptedSource.Received> rest() {
        return tenant.source().requests().stream().filter(request -> request.path().contains("/_api/")).toList();
    }

    private static JsonNode document(List<Message> messages, String prefix) {
        Message message = messages.stream().filter(each -> each.position().startsWith(prefix)).findFirst()
                .orElseThrow(() -> new AssertionError(prefix + " is not in " + access(messages)));
        try {
            return JSON.readTree(message.contents().get("permissions"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // what a run stored of each message, less the manifest, which holds the times of its requests
    private static List<String> stored(List<Message> messages) {
        return messages.stream().map(message -> message.position() + message.contents().entrySet().stream()
                .filter(entry -> !entry.getKey().equals("manifest.json")).sorted(Map.Entry.comparingByKey())
                .map(entry -> " " + entry.getKey() + "=" + new String(entry.getValue(), StandardCharsets.ISO_8859_1))
                .collect(Collectors.joining())).toList();
    }

    // what the second pass changes: the site's, a list's and two items' role assignments
    private void change() {
        tenant.siteAccess("hr", Grant.group("HR Owners", "Full Control"), Grant.user("megan", "Read"));
        tenant.inheritList("hr-news");
        tenant.itemAccess("hr-news", "party", Grant.user("lee", "Read"));
        tenant.inheritItem("hr-news", "welcome");
        tenant.itemAccess("hr-news", "lunch", Grant.user("megan", "Edit"));
    }

    @Test
    void aTextThatDoesNotAskReadsNoRoleAssignments() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("none")).assertCompleted();
            assertEquals(List.of(), access(engineCase.messages(TOPIC)));
            assertEquals(List.of(), rest());
            // the login of the REST API never ran: the only token is Graph's
            assertEquals(1, entra.issued());
        }
    }

    @Test
    void sitesStoresTheRoleAssignmentsOfEachSiteThatHasItsOwn() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("sites")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            // the site's own; its subsite inherits and has none; a personal site is on another host and is told so
            assertEquals(List.of(site("adele") + "skipped", site("hr") + "*").stream().sorted().toList(),
                    access(messages));
            JsonNode value = document(messages, site("hr")).get("value");
            // read to its last page, though a page holds two, with each member as the service gave it
            assertEquals(3, value.size());
            assertEquals("HR Owners", value.get(0).path("Member").path("LoginName").asText());
            assertEquals("i:0#.f|membership|adele@contoso.com", value.get(1).path("Member").path("LoginName").asText());
            assertEquals("adele@contoso.com", value.get(1).path("Member").path("Email").asText());
            assertEquals("Full Control", value.get(0).path("RoleDefinitionBindings").get(0).path("Name").asText());
            assertEquals(2, rest().stream().filter(request -> request.path()
                    .equals("/sites/hr/_api/web/roleassignments")).count());
            // no list or item was asked for
            assertTrue(rest().stream().noneMatch(request -> request.path().contains("/lists(")),
                    () -> rest().toString());
            Message skipped = messages.stream().filter(message -> message.position().equals(site("adele") + "skipped"))
                    .findFirst().orElseThrow();
            assertEquals(List.of("permissions-skipped"), skipped.contents().keySet().stream()
                    .filter(name -> !name.equals("manifest.json")).toList());
        }
    }

    @Test
    void listsAddsTheListsThatHaveRoleAssignmentsOfTheirOwn() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("lists")).assertCompleted();
            // a list that inherits its site's has no document
            assertEquals(List.of(list("hr", "hr-news") + "*", site("adele") + "skipped", site("hr") + "*").stream()
                    .sorted().toList(), access(engineCase.messages(TOPIC)));
            assertTrue(rest().stream().noneMatch(request -> request.path().contains("/items")));
        }
    }

    @Test
    void itemsAddsTheListItemsThatHaveRoleAssignmentsOfTheirOwn() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(List.of(item("hr-news", "party") + "*", item("hr-news", "welcome") + "*",
                    list("hr", "hr-news") + "*", site("adele") + "skipped", site("hr") + "*").stream().sorted()
                    .toList(), access(messages));
            assertEquals(2, document(messages, item("hr-news", "party")).get("value").size());
            // each list's items were enumerated in pages of the service's, with the property that says which have role
            // assignments of their own, and no item that inherits was asked for its role assignments
            List<String> requests = rest().stream().map(ScriptedSource.Received::target).toList();
            assertTrue(requests.stream().anyMatch(target -> target.contains("/items?$select=Id,HasUniqueRoleAssignments")),
                    requests::toString);
            assertTrue(requests.stream().noneMatch(target -> target.contains("items(" + tenant.listItemId("hr-news",
                    "lunch") + ")/roleassignments")), requests::toString);
            // the next page of the items is the service's link, whose token the walk keeps whole
            assertTrue(requests.stream().anyMatch(target -> target.contains("skiptoken")), requests::toString);
        }
    }

    @Test
    void aLaterPassWritesOnlyWhatChangedAndSaysWhatInheritsAgain() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            int first = engineCase.messages(TOPIC).size();
            // nothing changed: nothing written, though every object is asked again
            int asked = rest().size();
            engineCase.run(text("items")).assertCompleted();
            assertEquals(List.of(), access(since(engineCase.messages(TOPIC), first)));
            assertTrue(rest().size() > asked, "no delta covers role assignments: each pass asks again");

            change();
            int second = engineCase.messages(TOPIC).size();
            engineCase.run(text("items")).assertCompleted();
            assertEquals(List.of(item("hr-news", "lunch") + "*", item("hr-news", "party") + "*",
                            item("hr-news", "welcome") + "gone:3", list("hr", "hr-news") + "gone:3", site("hr") + "*")
                            .stream().sorted().toList(),
                    access(since(engineCase.messages(TOPIC), second)));
            // an item's record that it inherits again is a record, not a document
            Message gone = since(engineCase.messages(TOPIC), second).stream()
                    .filter(message -> message.position().startsWith(item("hr-news", "welcome"))).findFirst()
                    .orElseThrow();
            assertEquals(List.of("permissions-gone"), List.copyOf(gone.contents().keySet().stream()
                    .filter(name -> !name.equals("manifest.json")).toList()));

            // and the pass after it, with no change, writes none
            int third = engineCase.messages(TOPIC).size();
            engineCase.run(text("items")).assertCompleted();
            assertEquals(List.of(), access(since(engineCase.messages(TOPIC), third)));
        }
    }

    // more items' role assignments gone from one list in a pass than dc takes places in a batch (10,000): each bucket's
    // records are committed with its change, so the pass ends with a record for each; and so does the pass that finds
    // the list removed
    @Test
    void moreRoleAssignmentsGoneFromAListThanABatchTakesEndThePass() throws InterruptedException {
        int items = 10_500;
        tenant.pageSize(1000).restPageSize(500).list("hr", "big", "Big");
        for (int n = 0; n < items; n++) {
            tenant.listItem("big", "b" + n, "Item " + n).itemAccess("big", "b" + n, Grant.user("lee", "Read"));
        }
        String text = text("items").replace("budget 25000 per 1m", "budget 2500000 per 1m")
                .replace("budget 200000 per 24h", "budget 20000000 per 24h")
                .replace("budget 1250 per 1m", "budget 125000 per 1m");
        String big = "listitem:" + tenant.siteId("hr") + "/" + tenant.listId("big") + "/";
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text).assertCompleted();

            for (int n = 0; n < items; n++) {
                tenant.inheritItem("big", "b" + n);
            }
            int first = engineCase.messages(TOPIC).size();
            engineCase.run(text).assertCompleted();
            assertEquals(items, access(since(engineCase.messages(TOPIC), first)).stream()
                    .filter(position -> position.startsWith(big) && position.endsWith("gone:2")).count());

            for (int n = 0; n < items; n++) {
                tenant.itemAccess("big", "b" + n, Grant.user("lee", "Read"));
            }
            engineCase.run(text).assertCompleted();
            tenant.removeList("big");
            int third = engineCase.messages(TOPIC).size();
            engineCase.run(text).assertCompleted();
            assertEquals(items, access(since(engineCase.messages(TOPIC), third)).stream()
                    .filter(position -> position.startsWith(big) && position.endsWith("gone:4")).count());
        }
    }

    @Test
    void aListItemDeletedOrAListRemovedHasARecordThatItsRoleAssignmentsAreGone() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            int first = engineCase.messages(TOPIC).size();
            String party = item("hr-news", "party");
            String news = list("hr", "hr-news");
            String welcome = item("hr-news", "welcome");
            tenant.deleteListItem("hr-news", "party");
            engineCase.run(text("items")).assertCompleted();
            assertEquals(List.of(party + "gone:2"), access(since(engineCase.messages(TOPIC), first)));
            int second = engineCase.messages(TOPIC).size();
            tenant.removeList("hr-news");
            engineCase.run(text("items")).assertCompleted();
            // the list and the item it still had with role assignments of its own
            assertEquals(List.of(news + "gone:3", welcome + "gone:3").stream().sorted().toList(),
                    access(since(engineCase.messages(TOPIC), second)));
        }
    }

    @Test
    void aSiteThatIsGoneHasARecordForWhatWasStoredOfIt() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            int first = engineCase.messages(TOPIC).size();
            String site = site("hr");
            String news = list("hr", "hr-news");
            String party = item("hr-news", "party");
            String welcome = item("hr-news", "welcome");
            tenant.removeSite("hr-archive");
            tenant.removeSite("hr");
            engineCase.run(text("items")).assertCompleted();
            assertEquals(List.of(site + "gone:2", news + "gone:2", party + "gone:2", welcome + "gone:2").stream()
                    .sorted().toList(), access(since(engineCase.messages(TOPIC), first)));
        }
    }

    @Test
    void aListTheServiceDoesNotKnowHasARecordAndIsNotAFailure() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("lists")).assertCompleted();
            int first = engineCase.messages(TOPIC).size();
            tenant.restHides("hr-news");
            engineCase.run(text("lists")).assertCompleted();
            assertEquals(List.of(list("hr", "hr-news") + "gone:2"), access(since(engineCase.messages(TOPIC), first)));
        }
    }

    @Test
    void aLevelLoweredDropsWhatWasKeptWithNoRecordAndRaisedAgainStoresItAnew() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            int first = engineCase.messages(TOPIC).size();
            engineCase.run(text("sites")).assertCompleted();
            assertEquals(List.of(), access(since(engineCase.messages(TOPIC), first)));
            int second = engineCase.messages(TOPIC).size();
            engineCase.run(text("none")).assertCompleted();
            assertEquals(List.of(), access(since(engineCase.messages(TOPIC), second)));
            int third = engineCase.messages(TOPIC).size();
            engineCase.run(text("items")).assertCompleted();
            // every document anew: the state of the first pass was dropped, and the stream has them again
            assertEquals(List.of(item("hr-news", "party") + "*", item("hr-news", "welcome") + "*",
                    list("hr", "hr-news") + "*", site("hr") + "*").stream().sorted().toList(),
                    access(since(engineCase.messages(TOPIC), third)).stream()
                            .filter(position -> !position.endsWith("skipped")).toList());
        }
    }

    @Test
    void theRestTokenGoesToTheTenantsHostOnlyAndGraphsTokenToGraphOnly() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            List<ScriptedSource.Received> all = tenant.source().requests();
            List<ScriptedSource.Received> graph = all.stream().filter(request -> request.path().startsWith("/v1.0/"))
                    .toList();
            List<ScriptedSource.Received> sharePoint = rest();
            assertFalse(graph.isEmpty());
            assertFalse(sharePoint.isEmpty());
            for (ScriptedSource.Received request : graph) {
                String token = String.valueOf(request.header("Authorization")).replaceFirst("^Bearer ", "");
                assertTrue(entra.graphToken(token) && !entra.sharePointToken(token), request::line);
            }
            for (ScriptedSource.Received request : sharePoint) {
                String token = String.valueOf(request.header("Authorization")).replaceFirst("^Bearer ", "");
                assertTrue(entra.sharePointToken(token) && !entra.graphToken(token), request::line);
                assertEquals("application/json;odata=nometadata", request.header("Accept"), request::line);
            }
            // the app logged in twice: once for each host, and no token is in the stream
            assertEquals(2, entra.issued());
            assertEquals(List.of(), entra.refusals());
            for (Message message : engineCase.messages(TOPIC)) {
                String all2 = message.contents().values().stream()
                        .map(bytes -> new String(bytes, StandardCharsets.UTF_8)).collect(Collectors.joining());
                entra.tokens().forEach(token -> assertFalse(all2.contains(token), message.position()));
            }
        }
    }

    @Test
    void anAppThatProvesItselfWithASecretGetsATokenSharePointRefuses() throws InterruptedException {
        // Microsoft: app-only access to SharePoint's REST API takes a certificate; the other proofs are refused
        String secret = text("sites").replace("client key \"sharepoint-key\"", "client secret \"sharepoint-client-secret\"")
                .replace("    audience token endpoint\n", "");
        try (SpecificationCase engineCase = engineCase()) {
            Ending ending = engineCase.run(secret);
            assertTrue(ending.isFailed(), ending::toString);
            // no document of role assignments: the personal site's record that it is not read came before the refusal
            assertTrue(access(engineCase.messages(TOPIC)).stream().allMatch(position -> position.endsWith("skipped")));
            assertTrue(rest().stream().allMatch(request -> request.header("Authorization") != null));
        }
    }

    @Test
    void aRefusedRequestFailsTheRunWithTheRestApisCodeAndNoUrl() throws InterruptedException {
        tenant.restRefuses();
        try (SpecificationCase engineCase = engineCase()) {
            Ending ending = engineCase.run(text("sites"));
            ending.assertFailed(Codes.REFUSED);
            ending.assertFailed("403 System.UnauthorizedAccessException");
        }
    }

    @Test
    void aLoginThatListsNoOriginForTheTenantsHostFailsBeforeAnythingIsSent() throws InterruptedException {
        String unlisted = text("sites").replace("for \"https://contoso.sharepoint.com\"",
                "for \"https://elsewhere.sharepoint.com\"");
        try (SpecificationCase engineCase = engineCase()) {
            Ending ending = engineCase.run(unlisted);
            assertTrue(ending.isFailed(), ending::toString);
            assertEquals(List.of(), rest());
        }
    }

    // a run of two passes, the second after the changes, perhaps stopped by a publish its store refuses at a position,
    // and run again: the stream of the second
    private List<Message> twoPasses(String stop, int[] firstPass, Runnable change) throws InterruptedException {
        layOut();
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            firstPass[0] = engineCase.messages(TOPIC).size();
            change.run();
            if (stop != null) {
                Ending refused = engineCase.run(text("items"), RefusingContentStore.refusingFrom(engineCase.store(),
                        TOPIC, stop));
                assertTrue(refused.isFailed(), stop);
            }
            engineCase.run(text("items")).assertCompleted();
            return engineCase.messages(TOPIC);
        }
    }

    @Test
    void aPassStoppedAtAnyPositionAndResumedWritesWhatTheRunNothingDisturbedWrote() throws InterruptedException {
        int[] first = new int[1];
        List<Message> reference = twoPasses(null, first, this::change);
        // the pass that writes each kind of change: every position of the second pass
        List<String> positions = since(reference, first[0]).stream().map(Message::position)
                .filter(position -> position.contains("/permissions:")).toList();
        assertTrue(positions.stream().anyMatch(position -> position.contains("/permissions:")), positions::toString);
        for (String stop : positions) {
            int[] earlier = new int[1];
            List<Message> resumed = twoPasses(stop, earlier, this::change);
            List<String> positions2 = since(resumed, earlier[0]).stream().map(Message::position).toList();
            assertEquals(positions2.size(), positions2.stream().distinct().count(), stop);
            assertEquals(stored(reference), stored(resumed), stop);
        }
    }

    private static final String ITEM = "0f1e2d3c-4b5a-4968-8776-a5b4c3d2e1f0";

    private static String linkGroup(String kind, String share) {
        return "SharingLinks." + ITEM + "." + kind + "." + share;
    }

    private static final String ORG = "11111111-aaaa-4bbb-8ccc-111111111111";
    private static final String ANON = "22222222-aaaa-4bbb-8ccc-222222222222";
    private static final String FLEX = "33333333-aaaa-4bbb-8ccc-333333333333";

    private void withSharingLinks() {
        tenant.itemAccess("hr-news", "welcome", Grant.user("adele", "Read"),
                Grant.group(linkGroup("OrganizationView", ORG), "Read"),
                Grant.group(linkGroup("AnonymousEdit", ANON), "Edit"),
                Grant.group(linkGroup("Flexible", FLEX), "Read"));
    }

    @Test
    void theGroupsOfSharingLinksLoseTheirShareIdUnlessTheLinkNeedsASignInOrTheTextKeepsThem()
            throws InterruptedException {
        withSharingLinks();
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            JsonNode value = document(messages, item("hr-news", "welcome")).get("value");
            assertEquals(4, value.size());
            // a user is as it is; the link that needs a sign-in keeps its share id; the others lose it, and say so
            assertEquals("i:0#.f|membership|adele@contoso.com", value.get(0).path("Member").path("LoginName").asText());
            assertTrue(value.get(0).path("@sharepoint.withheld").isMissingNode());
            assertEquals(linkGroup("OrganizationView", ORG), value.get(1).path("Member").path("LoginName").asText());
            assertTrue(value.get(1).path("@sharepoint.withheld").isMissingNode());
            for (int n : new int[] {2, 3}) {
                JsonNode assignment = value.get(n);
                String kind = n == 2 ? "AnonymousEdit" : "Flexible";
                assertEquals("SharingLinks." + ITEM + "." + kind + ".withheld",
                        assignment.path("Member").path("LoginName").asText());
                assertEquals("SharingLinks." + ITEM + "." + kind + ".withheld",
                        assignment.path("Member").path("Title").asText());
                assertEquals(List.of("Member.LoginName", "Member.Title"), List.of(
                        assignment.path("@sharepoint.withheld").get(0).asText(),
                        assignment.path("@sharepoint.withheld").get(1).asText()));
            }
            // no message of the stream holds the share ids that were left out; the one that needs a sign-in is kept
            String all = messages.stream().flatMap(message -> message.contents().entrySet().stream()
                    .filter(entry -> !entry.getKey().equals("manifest.json")).map(Map.Entry::getValue))
                    .map(bytes -> new String(bytes, StandardCharsets.UTF_8)).collect(Collectors.joining());
            assertFalse(all.contains(ANON) || all.contains(FLEX));
            assertTrue(all.contains(ORG));
        }
    }

    @Test
    void keepUrlsStoresTheGroupsOfSharingLinksAsTheServiceGaveThem() throws InterruptedException {
        withSharingLinks();
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(keeping("items")).assertCompleted();
            JsonNode value = document(engineCase.messages(TOPIC), item("hr-news", "welcome")).get("value");
            assertEquals(linkGroup("AnonymousEdit", ANON), value.get(2).path("Member").path("LoginName").asText());
            assertEquals(linkGroup("Flexible", FLEX), value.get(3).path("Member").path("Title").asText());
            assertTrue(value.get(2).path("@sharepoint.withheld").isMissingNode());
        }
    }

    @Test
    void aListThatIsGoneHasItsItemsRecordsInThePassThatFoundItAndAStopDoesNotChangeThat()
            throws InterruptedException {
        int[] first = new int[1];
        List<Message> reference = twoPasses(null, first, () -> tenant.restHides("hr-news"));
        // the list and both its items with role assignments of their own, all in the second pass
        assertEquals(List.of(item("hr-news", "party") + "gone:2", item("hr-news", "welcome") + "gone:2",
                list("hr", "hr-news") + "gone:2").stream().sorted().toList(),
                access(since(reference, first[0])));
        List<String> stops = since(reference, first[0]).stream().map(Message::position)
                .filter(position -> position.contains("/permissions:")).toList();
        for (String stop : stops) {
            List<Message> resumed = twoPasses(stop, new int[1], () -> tenant.restHides("hr-news"));
            assertEquals(stored(reference), stored(resumed), stop);
        }
    }

    @Test
    void aListDeletedDuringTheScanOfItsItemsIsGoneWithTheItemsTheStateHeld() throws InterruptedException {
        int[] first = new int[1];
        // the page after item 2 is the second page: the list is deleted after the first
        List<Message> reference = twoPasses(null, first, () -> tenant.restDeletesDuringScan("hr-news", 2));
        assertEquals(List.of(item("hr-news", "party") + "gone:2", item("hr-news", "welcome") + "gone:2",
                list("hr", "hr-news") + "gone:2").stream().sorted().toList(),
                access(since(reference, first[0])));
        for (String stop : since(reference, first[0]).stream().map(Message::position)
                .filter(position -> position.contains("/permissions:")).toList()) {
            List<Message> resumed = twoPasses(stop, new int[1], () -> tenant.restDeletesDuringScan("hr-news", 2));
            assertEquals(stored(reference), stored(resumed), stop);
        }
        // and the pass after it asks again and writes nothing: the list's parts are gone
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            tenant.restHides("hr-news");
            engineCase.run(text("items")).assertCompleted();
            int second = engineCase.messages(TOPIC).size();
            engineCase.run(text("items")).assertCompleted();
            assertEquals(List.of(), access(since(engineCase.messages(TOPIC), second)));
        }
    }

    @Test
    void aFirstPassStoppedAtEachRoleAssignmentIsResumedToTheSameStream() throws InterruptedException {
        List<Message> reference;
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("items")).assertCompleted();
            reference = engineCase.messages(TOPIC);
        }
        List<String> stops = new ArrayList<>(reference.stream().map(Message::position)
                .filter(position -> position.contains("/permissions:")).toList());
        assertEquals(5, stops.size(), stops::toString);
        for (String stop : stops) {
            layOut();
            try (SpecificationCase engineCase = engineCase()) {
                Ending refused = engineCase.run(text("items"), RefusingContentStore.refusingFrom(engineCase.store(),
                        TOPIC, stop));
                assertTrue(refused.isFailed(), stop);
                List<Message> interrupted = engineCase.messages(TOPIC);
                engineCase.run(text("items")).assertCompleted();
                List<Message> resumed = engineCase.messages(TOPIC);
                assertEquals(List.of(), StreamGuarantees.broken(reference, interrupted, resumed), stop);
                assertEquals(stored(reference), stored(resumed), stop);
            }
        }
    }
}
