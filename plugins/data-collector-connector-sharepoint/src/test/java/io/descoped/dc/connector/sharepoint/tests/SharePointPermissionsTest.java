package io.descoped.dc.connector.sharepoint.tests;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.connector.sharepoint.simulator.GraphTenant;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.StreamGuarantees;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code permissions} of {@code sharepoint 1}: who has access to a library, and to each folder and file in it, as Graph
 * lists the permissions of a drive item, with the sharing changes of its delta, against the simulated tenant. A text
 * without the word asks for none of it.
 */
class SharePointPermissionsTest {

    static final String GRAPH = "https://graph.microsoft.com";
    static final String FILES = "https://contoso.sharepoint.com";
    static final String TOPIC = "sharepoint-access";
    static final String TEXT = """
            specification ACCESS "Who has access" {
              uses api 1, sharepoint 1
              topic "sharepoint-access"
              source "https://graph.microsoft.com/v1.0"

              sharepoint contoso {
                sites all
                lists none
                site-pages none
                files up to 1 MB
              }
            }
            """;

    private static final ObjectMapper JSON = new ObjectMapper();

    private GraphTenant tenant;

    @BeforeEach
    void layOut() {
        tenant = new GraphTenant(GRAPH + "/v1.0", FILES).pageSize(5);
        tenant.site("hr", "/sites/hr").drive("hr", "docs", "Documents");
        tenant.file("docs", "handbook.txt", "The handbook").file("docs", "leave.txt", "Leave")
                .folder("docs", "forms").fileIn("docs", "forms", "form1.txt", "A form");
    }

    private static String text(String more) {
        return more.isEmpty() ? TEXT : TEXT.replace("files up to 1 MB", "files up to 1 MB\n    " + more.replace("\n",
                "\n    "));
    }

    private SpecificationCase engineCase() {
        SpecificationCase engineCase = SpecificationCase.open().scripted(GRAPH).scripted(FILES);
        engineCase.source().script(tenant::answer);
        engineCase.source().answerHeaders(request -> tenant.headers());
        return engineCase;
    }

    private String item(String key) {
        return "item:" + tenant.driveId("docs") + "/" + tenant.itemId("docs", key) + ":";
    }

    // the requests of a scripted source after the first n, for a pass
    private static List<ScriptedSource.Received> after(SpecificationCase engineCase, int n) {
        List<ScriptedSource.Received> all = engineCase.source().requests();
        return all.subList(n, all.size());
    }

    private static List<ScriptedSource.Received> permissionRequests(List<ScriptedSource.Received> requests) {
        return requests.stream().filter(request -> request.path().endsWith("/permissions")).toList();
    }

    private static List<ScriptedSource.Received> deltas(List<ScriptedSource.Received> requests) {
        return requests.stream().filter(request -> request.path().endsWith("/root/delta")).toList();
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // what a run stored of each message, less the manifest, which holds the times of its requests
    private static List<String> stored(List<Message> messages) {
        return messages.stream().map(message -> message.position() + message.contents().entrySet().stream()
                .filter(entry -> !entry.getKey().equals("manifest.json"))
                .sorted(Map.Entry.comparingByKey())
                .map(entry -> " " + entry.getKey() + "=" + new String(entry.getValue(), StandardCharsets.ISO_8859_1))
                .collect(Collectors.joining())).toList();
    }

    private static Message at(List<Message> messages, String position) {
        return messages.stream().filter(message -> message.position().equals(position)).findFirst()
                .orElseThrow(() -> new AssertionError(position + " not in " + messages.stream()
                        .map(Message::position).toList()));
    }

    private static String itemPosition(List<Message> messages, String prefix) {
        return messages.stream().map(Message::position).filter(position -> position.startsWith(prefix)
                && !position.contains("/permissions")).findFirst().orElseThrow();
    }

    @Test
    void aTextWithoutPermissionsAsksForNoneOfThem() throws InterruptedException {
        tenant.grant("docs", "handbook.txt", "Robin Danielsen", "write").shareLink("docs", "leave.txt", "view",
                "anonymous");
        List<String> plain;
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("")).assertCompleted();
            plain = stored(engineCase.messages(TOPIC));
            assertEquals(List.of(), permissionRequests(engineCase.source().requests()));
            engineCase.source().requests().forEach(request -> {
                assertNull(request.header("Prefer"), request::line);
                assertNull(request.header("deltaExcludeParent"), request::line);
            });
            assertTrue(plain.stream().noneMatch(message -> message.contains("sharedChanged")
                    || message.contains("permissions")));
        }
        layOut();
        tenant.grant("docs", "handbook.txt", "Robin Danielsen", "write").shareLink("docs", "leave.txt", "view",
                "anonymous");
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions none")).assertCompleted();
            assertEquals(plain, stored(engineCase.messages(TOPIC)));
            assertEquals(List.of(), permissionRequests(engineCase.source().requests()));
        }
    }

    @Test
    void librariesStoresTheLibraryRootsPermissionsAndNoOtherItemsAndLeavesAnAnonymousLinksUrlOut()
            throws InterruptedException {
        tenant.grant("docs", "root", "Robin Danielsen", "write").shareLink("docs", "root", "view", "anonymous")
                .shareLink("docs", "root", "view", "organization").grant("docs", "handbook.txt", "Judith Clemons",
                        "read");
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions libraries")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            List<String> permissions = messages.stream().map(Message::position)
                    .filter(position -> position.endsWith("/permissions")).toList();
            String root = itemPosition(messages, item("root"));
            assertEquals(List.of(root + "/permissions"), permissions);
            // six permissions, five a page: two requests, for the root alone
            assertEquals(2, permissionRequests(engineCase.source().requests()).size());
            // right after the root's own entry
            int at = messages.stream().map(Message::position).toList().indexOf(root);
            assertEquals(root + "/permissions", messages.get(at + 1).position());

            JsonNode value = json(at(messages, root + "/permissions").text("permissions")).path("value");
            // SharePoint's three groups, a user, the two links
            assertEquals(6, value.size());
            JsonNode anonymous = value.get(4);
            assertEquals("anonymous", anonymous.path("link").path("scope").asText());
            assertEquals("view", anonymous.path("link").path("type").asText());
            assertFalse(anonymous.path("link").has("webUrl"));
            assertFalse(anonymous.has("shareId"));
            assertEquals("link.webUrl", anonymous.path("@sharepoint.withheld").get(0).asText());
            assertEquals("shareId", anonymous.path("@sharepoint.withheld").get(1).asText());
            // a link that needs a sign-in keeps its URL
            JsonNode organization = value.get(5);
            assertEquals("organization", organization.path("link").path("scope").asText());
            assertTrue(organization.path("link").path("webUrl").asText().contains("link-token-2"));
            assertTrue(organization.has("shareId"));
            assertFalse(organization.has("@sharepoint.withheld"));
            assertEquals("Robin Danielsen", value.get(3).path("grantedToV2").path("user").path("displayName")
                    .asText());
            // the anonymous link's token is nowhere in the topic
            assertTrue(messages.stream().flatMap(message -> message.contents().values().stream())
                    .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                    .noneMatch(content -> content.contains("link-token-1")));
            // the delta asks for sharing changes, and the first pass lists the whole drive
            deltas(engineCase.source().requests()).forEach(request -> {
                assertTrue(request.header("Prefer").contains("deltashowsharingchanges"), request::line);
                assertNull(request.header("deltaExcludeParent"), request::line);
            });
        }
    }

    @Test
    void linksKeepUrlsStoresTheUrlOfAnAnonymousLinkToo() throws InterruptedException {
        tenant.shareLink("docs", "leave.txt", "edit", "anonymous");
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions files\nlinks keep-urls")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            Message leave = at(messages, itemPosition(messages, item("leave.txt")) + "/permissions");
            JsonNode link = json(leave.text("permissions")).path("value").get(3).path("link");
            assertTrue(link.path("webUrl").asText().contains("link-token-1"));
            assertEquals("anonymous", link.path("scope").asText());
        }
    }

    @Test
    void filesStoresEachItemsEffectivePermissionsRightAfterTheItemAndAReadsEachOnce() throws InterruptedException {
        tenant.grant("docs", "handbook.txt", "Robin Danielsen", "write").shareLink("docs", "leave.txt", "view",
                "anonymous").invite("docs", "forms", "jd@contoso.com", "write");
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions files")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            List<String> positions = messages.stream().map(Message::position).toList();
            // the root, the folder and the three files each have one, right after the item
            for (String key : List.of("handbook.txt", "leave.txt", "forms", "forms/form1.txt")) {
                String position = itemPosition(messages, item(key));
                assertEquals(position + "/permissions", positions.get(positions.indexOf(position) + 1), key);
            }
            assertEquals(5, positions.stream().filter(position -> position.endsWith("/permissions")).count());
            assertEquals(5, permissionRequests(engineCase.source().requests()).size());

            JsonNode handbook = json(at(messages, itemPosition(messages, item("handbook.txt")) + "/permissions")
                    .text("permissions")).path("value");
            assertEquals(4, handbook.size());
            assertEquals("write", handbook.get(3).path("roles").get(0).asText());
            JsonNode leave = json(at(messages, itemPosition(messages, item("leave.txt")) + "/permissions")
                    .text("permissions")).path("value");
            assertFalse(leave.toString().contains("link-token"));
            JsonNode forms = json(at(messages, itemPosition(messages, item("forms")) + "/permissions")
                    .text("permissions")).path("value");
            assertEquals("jd@contoso.com", forms.get(3).path("invitation").path("email").asText());
            // a file in the folder inherits its folder's permissions: Graph lists the same
            assertEquals(forms, json(at(messages, itemPosition(messages, item("forms/form1.txt")) + "/permissions")
                    .text("permissions")).path("value"));
        }
    }

    @Test
    void aPermissionListGraphPagesIsReadToItsEnd() throws InterruptedException {
        tenant.pageSize(3);
        for (int n = 0; n < 4; n++) {
            tenant.grant("docs", "handbook.txt", "User " + n, "read");
        }
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions files")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            JsonNode value = json(at(messages, itemPosition(messages, item("handbook.txt")) + "/permissions")
                    .text("permissions")).path("value");
            assertEquals(7, value.size());
            // three a page: three requests for it, and one each for the four others
            assertEquals(3 + 4, permissionRequests(engineCase.source().requests()).size());
        }
    }

    @Test
    void aLaterPassThatChangesOneFilesSharingWritesOnlyThatPermission() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions files")).assertCompleted();
            int written = engineCase.messages(TOPIC).size();
            int asked = engineCase.source().requests().size();

            tenant.grant("docs", "handbook.txt", "Robin Danielsen", "write");
            engineCase.run(text("permissions files")).assertCompleted();
            List<Message> second = engineCase.messages(TOPIC).subList(written, engineCase.messages(TOPIC).size());
            String handbook = itemPosition(engineCase.messages(TOPIC), item("handbook.txt"));
            // the item, which the delta gave, and its permissions, nothing else
            assertEquals(List.of(handbook, handbook + "/permissions"), second.stream().map(Message::position)
                    .toList());
            assertEquals(4, json(second.get(1).text("permissions")).path("value").size());
            List<ScriptedSource.Received> requests = after(engineCase, asked);
            assertEquals(1, permissionRequests(requests).size());
            assertEquals(1, deltas(requests).size());
            // a delta that reads changes asks for the items that changed, not the folders above them
            assertEquals("true", deltas(requests).getFirst().header("deltaExcludeParent"));
            assertTrue(deltas(requests).getFirst().header("Prefer").contains("deltashowsharingchanges"));
            assertTrue(second.getFirst().text("item").contains("\"@microsoft.graph.sharedChanged\":\"True\""));

            // a pass with nothing changed writes nothing and reads no permission
            written = engineCase.messages(TOPIC).size();
            asked = engineCase.source().requests().size();
            engineCase.run(text("permissions files")).assertCompleted();
            assertEquals(written, engineCase.messages(TOPIC).size());
            assertEquals(List.of(), permissionRequests(after(engineCase, asked)));
        }
    }

    @Test
    void aFolderWhoseSharingChangedHasTheDrivesPermissionsReadAgainAndTheSweepEnds() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions files")).assertCompleted();
            int written = engineCase.messages(TOPIC).size();
            int asked = engineCase.source().requests().size();

            tenant.grant("docs", "forms", "Robin Danielsen", "write");
            engineCase.run(text("permissions files")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            List<Message> second = messages.subList(written, messages.size());
            List<String> positions = second.stream().map(Message::position).toList();
            String forms = itemPosition(messages, item("forms"));
            // the folder's item, and the permissions of every item of the drive, the file below the folder with the
            // new grant: no other item and no content
            assertEquals(1, positions.stream().filter(position -> !position.endsWith("/permissions")).count());
            assertEquals(forms, positions.getFirst());
            assertEquals(5, positions.stream().filter(position -> position.endsWith("/permissions")).count());
            JsonNode form1 = json(at(second, itemPosition(messages, item("forms/form1.txt")) + "/permissions")
                    .text("permissions")).path("value");
            assertEquals("Robin Danielsen", form1.get(form1.size() - 1).path("grantedToV2").path("user")
                    .path("displayName").asText());
            List<ScriptedSource.Received> requests = after(engineCase, asked);
            assertEquals(5, permissionRequests(requests).size());
            assertTrue(requests.stream().noneMatch(request -> request.path().equals(GraphTenant.DOWNLOAD)));

            // the sweep is over: the next pass asks for the changes alone
            asked = engineCase.source().requests().size();
            written = messages.size();
            engineCase.run(text("permissions files")).assertCompleted();
            assertEquals(written, engineCase.messages(TOPIC).size());
            assertEquals(1, deltas(after(engineCase, asked)).size());
            assertEquals(List.of(), permissionRequests(after(engineCase, asked)));
        }
    }

    @Test
    void aFilesPermissionsGoWithItWhenItIsDeleted() throws InterruptedException {
        tenant.grant("docs", "leave.txt", "Robin Danielsen", "read");
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions files")).assertCompleted();
            int written = engineCase.messages(TOPIC).size();
            tenant.delete("docs", "leave.txt");
            engineCase.run(text("permissions files")).assertCompleted();
            List<Message> second = engineCase.messages(TOPIC).subList(written, engineCase.messages(TOPIC).size());
            String deleted = item("leave.txt") + "deleted:2";
            assertEquals(List.of(deleted, deleted + "/permissions"), second.stream().map(Message::position)
                    .toList());
            assertEquals("{}", second.get(1).text("permissions-gone"));
            assertFalse(second.get(1).contents().containsKey("permissions"));
        }
    }

    @Test
    void aFileGraphListsAndAnswers404ForGetsARecordThatItsPermissionsAreGone() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.source().script(request -> request.path().contains(tenant.itemId("docs", "leave.txt"))
                    && request.path().endsWith("/permissions")
                    ? ScriptedSource.Answer.json(404, "{\"error\":{\"code\":\"itemNotFound\"}}")
                    : tenant.answer(request));
            engineCase.run(text("permissions files")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            Message leave = at(messages, itemPosition(messages, item("leave.txt")) + "/permissions");
            assertEquals("{}", leave.text("permissions-gone"));
        }
    }

    @Test
    void aRefusalOfAnItemsPermissionsFailsTheRunWithoutTheBody() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.source().script(request -> request.path().contains(tenant.itemId("docs", "leave.txt"))
                    && request.path().endsWith("/permissions")
                    ? ScriptedSource.Answer.json(403, "{\"error\":{\"code\":\"accessDenied\","
                    + "\"message\":\"secret-in-the-message\"}}")
                    : tenant.answer(request));
            Ending ending = engineCase.run(text("permissions files")).assertFailed(Codes.REFUSED);
            assertTrue(ending.causes().stream().noneMatch(cause -> cause.contains("secret-in-the-message")),
                    ending.causes()::toString);
        }
    }

    @Test
    void aLevelAboveTheOneADeltaLinkWasMadeForListsTheDriveAgainAndALowerOneDoesNot() throws InterruptedException {
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions libraries")).assertCompleted();
            assertEquals(1, permissionRequests(engineCase.source().requests()).size());
            int written = engineCase.messages(TOPIC).size();
            int asked = engineCase.source().requests().size();

            engineCase.run(text("permissions files")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            List<String> second = messages.subList(written, messages.size()).stream().map(Message::position).toList();
            // the drive from its start: each item again, each with its permissions
            assertEquals(5, second.stream().filter(position -> position.endsWith("/permissions")).count());
            assertEquals(5, permissionRequests(after(engineCase, asked)).size());
            assertTrue(second.contains(itemPosition(messages, item("handbook.txt"))));

            // fewer permissions: the delta link serves, nothing is written, no permission is read
            written = messages.size();
            asked = engineCase.source().requests().size();
            engineCase.run(text("permissions libraries")).assertCompleted();
            engineCase.run(text("")).assertCompleted();
            assertEquals(written, engineCase.messages(TOPIC).size());
            assertEquals(List.of(), permissionRequests(after(engineCase, asked)));
            after(engineCase, asked).stream().filter(request -> request.path().endsWith("/root/delta"))
                    .skip(1).forEach(request -> assertNull(request.header("Prefer"), request::line));
        }
    }

    @Test
    void aLinkWithNoScopeIsTakenAsAnonymousAndItsCredentialsAreWithheld() throws InterruptedException {
        tenant.shareLink("docs", "leave.txt", "embed", null);
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions files")).assertCompleted();
            List<Message> messages = engineCase.messages(TOPIC);
            Message leave = at(messages, itemPosition(messages, item("leave.txt")) + "/permissions");
            JsonNode permission = json(leave.text("permissions")).path("value").get(3);
            JsonNode link = permission.path("link");
            assertFalse(link.has("scope"));
            assertEquals("embed", link.path("type").asText());
            assertFalse(link.has("webUrl"));
            assertFalse(link.has("webHtml"));
            assertFalse(permission.has("shareId"));
            assertEquals(List.of("link.webUrl", "link.webHtml", "shareId"), List.of(
                    permission.path("@sharepoint.withheld").get(0).asText(),
                    permission.path("@sharepoint.withheld").get(1).asText(),
                    permission.path("@sharepoint.withheld").get(2).asText()));
            assertTrue(messages.stream().flatMap(message -> message.contents().values().stream())
                    .map(bytes -> new String(bytes, StandardCharsets.UTF_8))
                    .noneMatch(content -> content.contains("link-token-1")));
        }
    }

    @Test
    void aSweepOwedWhenTheLevelDropsIsNotLeftToAnOldPassWhenItRisesAgain() throws InterruptedException {
        tenant.pageSize(2);
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text("permissions files")).assertCompleted();
            int written = engineCase.messages(TOPIC).size();
            tenant.grant("docs", "forms", "Robin Danielsen", "write");
            // the second pass is stopped in its sweep: at the last permissions it writes
            String stop = itemPosition(engineCase.messages(TOPIC), item("forms/form1.txt")) + "/permissions";
            Ending refused = engineCase.run(text("permissions files"), RefusingContentStore.refusingFrom(
                    engineCase.store(), TOPIC, stop));
            assertTrue(refused.isFailed());

            // the level drops: this pass owes no sweep and the stopped one is dropped
            engineCase.run(text("permissions libraries")).assertCompleted();
            // and rises again: the drive is listed again once, with no sweep of the old pass beside it
            int asked = engineCase.source().requests().size();
            engineCase.run(text("permissions files")).assertCompleted();
            List<ScriptedSource.Received> requests = after(engineCase, asked);
            // each of the five items once (a list of permissions is two pages here)
            assertEquals(5, permissionRequests(requests).stream().map(ScriptedSource.Received::path).distinct()
                    .count());
            // the five items, two a page, once
            assertEquals(3, deltas(requests).size());
            assertEquals(1, restarts(engineCase).stream().filter(restart -> restart.endsWith(" sharepoint.reread"))
                    .count(), restarts(engineCase)::toString);
            assertTrue(engineCase.messages(TOPIC).size() > written);

            // and it is over: the next pass asks for the changes alone
            asked = engineCase.source().requests().size();
            engineCase.run(text("permissions files")).assertCompleted();
            assertEquals(1, deltas(after(engineCase, asked)).size());
            assertEquals(List.of(), permissionRequests(after(engineCase, asked)));
        }
    }

    private static List<String> restarts(SpecificationCase engineCase) throws InterruptedException {
        List<String> restarts = new ArrayList<>();
        for (Message message : engineCase.messages(TOPIC + "-pages")) {
            for (JsonNode restart : json(new String(message.contents().get("mark"), StandardCharsets.UTF_8))
                    .path("restarts")) {
                restarts.add(restart.path("part").asText() + " " + restart.path("code").asText());
            }
        }
        return restarts;
    }

    // the changes of a second pass: a user for a file, a link for another, a folder's sharing, a file deleted
    private void change() {
        tenant.grant("docs", "handbook.txt", "Robin Danielsen", "write").shareLink("docs", "root", "edit",
                "organization").grant("docs", "forms", "Judith Clemons", "read").delete("docs", "leave.txt");
    }

    @Test
    void aPassStoppedAnywhereAndResumedWritesTheStreamNothingStopped() throws InterruptedException {
        String text = text("permissions files");
        List<Message> reference;
        int first;
        try (SpecificationCase engineCase = engineCase()) {
            engineCase.run(text).assertCompleted();
            first = engineCase.messages(TOPIC).size();
            change();
            engineCase.run(text).assertCompleted();
            reference = engineCase.messages(TOPIC);
        }
        assertTrue(reference.size() - first > 8, () -> "positions of the second pass " + (reference.size() - first));
        for (int at = first; at < reference.size(); at++) {
            String stop = reference.get(at).position();
            layOut();
            try (SpecificationCase engineCase = engineCase()) {
                engineCase.run(text).assertCompleted();
                change();
                Ending refused = engineCase.run(text, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                        stop));
                assertTrue(refused.isFailed(), stop);
                List<Message> interrupted = engineCase.messages(TOPIC);
                engineCase.run(text).assertCompleted();
                List<Message> resumed = engineCase.messages(TOPIC);
                assertEquals(List.of(), StreamGuarantees.broken(reference.subList(first, reference.size()),
                        interrupted.subList(Math.min(first, interrupted.size()), interrupted.size()),
                        resumed.subList(first, resumed.size())), stop);
                assertEquals(stored(reference), stored(resumed), stop);
            }
        }
    }
}
