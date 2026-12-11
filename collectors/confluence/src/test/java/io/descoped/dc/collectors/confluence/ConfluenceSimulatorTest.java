package io.descoped.dc.collectors.confluence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The simulated Atlassian against the published files it is built from: Atlassian's REST API v2 and v1 and the
 * metadata of its issuer. What the golden runs do not reach: the checks of the listings (the most of 250, the sorts, the
 * statuses and their defaults, the cursor), the single page and blog post, the download's refusals, the file host, the
 * points and the 429, the changes a test makes to the site, and the issuer's refusals. A plain client, which follows no
 * redirect.
 */
@ExtendWith(TestServerExtension.class)
class ConfluenceSimulatorTest {

    static final String CLOUD = "/ex/confluence/" + ConfluenceSite.CLOUD_ID;
    static final String BEARER = "Bearer " + ConfluenceSimulator.SCOPED_TOKEN;
    static final ObjectMapper MAPPER = new ObjectMapper();

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        ConfluenceSources.reset();
    }

    HttpResponse<String> send(HttpRequest.Builder request) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()) {
            return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
        }
    }

    HttpResponse<String> gateway(String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(testServer.testURL("/simulated/confluence" + CLOUD + path))).GET();
        if (headers.length > 0) {
            request.headers(headers);
        }
        return send(request);
    }

    // with the scoped token
    HttpResponse<String> get(String path) throws IOException, InterruptedException {
        return gateway(path, "Authorization", BEARER);
    }

    HttpResponse<String> issuer(String path, String contentType, String body, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(testServer.testURL("/simulated/atlassian-auth" + path)));
        if (body == null) {
            request.GET();
        } else {
            request.header("Content-Type", contentType).POST(HttpRequest.BodyPublishers.ofString(body));
        }
        if (headers.length > 0) {
            request.headers(headers);
        }
        return send(request);
    }

    HttpResponse<String> files(String path, String... headers) throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(testServer.testURL("/simulated/atlassian-files" + path))).GET();
        if (headers.length > 0) {
            request.headers(headers);
        }
        return send(request);
    }

    static JsonNode json(HttpResponse<String> response) throws IOException {
        return MAPPER.readTree(response.body());
    }

    // the ids of every thing of a listing, following _links.next with the client's own headers only
    List<String> walk(String start) throws Exception {
        List<String> ids = new ArrayList<>();
        String next = start;
        while (next != null) {
            HttpResponse<String> page = get(next);
            assertEquals(200, page.statusCode(), next);
            JsonNode body = json(page);
            body.get("results").forEach(result -> ids.add(result.get("id").asText()));
            JsonNode link = body.get("_links").get("next");
            assertEquals(link != null, page.headers().firstValue("Link").orElseThrow().contains("rel=\"next\""));
            next = link == null ? null : link.asText();
            assertTrue(next == null || next.startsWith("/wiki/api/v2/") && next.contains("?cursor="), String.valueOf(next));
        }
        return ids;
    }

    @Test
    void thatOnlyAIssuedTokenOrTheScopedTokenGetsIn() throws Exception {
        assertEquals(401, gateway("/wiki/api/v2/spaces").statusCode());
        assertEquals(401, gateway("/wiki/api/v2/spaces", "Authorization", "Bearer made-up").statusCode());
        assertEquals(401, gateway("/wiki/api/v2/spaces", "Authorization", "Basic bWFkZTp1cA==").statusCode());
        assertEquals(200, get("/wiki/api/v2/spaces").statusCode());
        HttpResponse<String> token = issuer("/oauth/token", "application/x-www-form-urlencoded", "grant_type=client_credentials&client_id="
                + AtlassianIssuer.CLIENT_ID + "&client_secret=" + AtlassianIssuer.CLIENT_SECRET);
        String issued = json(token).get("access_token").asText();
        assertEquals(200, gateway("/wiki/api/v2/spaces", "Authorization", "Bearer " + issued).statusCode());
        // not this site
        HttpResponse<String> other = send(HttpRequest.newBuilder(URI.create(testServer.testURL(
                "/simulated/confluence/ex/confluence/00000000-0000-0000-0000-000000000000/wiki/api/v2/spaces")))
                .header("Authorization", BEARER).GET());
        assertEquals(404, other.statusCode());
        assertEquals(405, send(HttpRequest.newBuilder(URI.create(testServer.testURL("/simulated/confluence" + CLOUD + "/wiki/api/v2/spaces")))
                .header("Authorization", BEARER).DELETE()).statusCode());
    }

    @Test
    void thatAListingPagesByItsCursorInItsSort() throws Exception {
        String start = "/wiki/api/v2/pages?limit=250&sort=-modified-date&body-format=storage&status=current&status=archived&status=trashed&status=deleted";
        HttpResponse<String> first = get(start);
        assertEquals("application/json", first.headers().firstValue("Content-Type").orElseThrow());
        JsonNode body = json(first);
        assertEquals(4, body.get("results").size(), "four to a page, whatever the limit");
        assertTrue(body.get("results").get(0).has("body"), "the body asked for is in the listing");
        assertEquals("storage", body.get("results").get(0).get("body").get("storage").get("representation").asText());
        assertEquals(ConfluenceSite.SITE_BASE, body.get("_links").get("base").asText());
        List<String> ids = walk(start);
        // newest change first; the two at the same minute in the order of their ids, newest id first
        assertEquals(List.of("300007", "300001", "300012", "300011", "300010", "300009", "300003", "300008", "300006", "300005",
                "300004", "300002"), ids);
        assertEquals(List.of("300001", "300002", "300003", "300004", "300005", "300006", "300007", "300008", "300009", "300010",
                "300011", "300012"), walk("/wiki/api/v2/pages?sort=id&status=current&status=archived&status=trashed").stream().sorted().toList());
        ConfluenceSources.confluence().pageSize(5);
        assertEquals(12, walk(start).size());
        ConfluenceSources.confluence().pageSize(250);
        String ascending = json(get("/wiki/api/v2/pages?sort=modified-date&limit=2")).get("results").get(0).get("id").asText();
        assertEquals("300002", ascending, "oldest change first");
    }

    @Test
    void thatEachListingTakesItsOwnStatusesAndDefaults() throws Exception {
        // pages: current and archived by default, so not the trashed one
        assertEquals(11, walk("/wiki/api/v2/pages").size());
        assertEquals(List.of("300012"), walk("/wiki/api/v2/pages?status=trashed"));
        assertEquals(List.of(), walk("/wiki/api/v2/pages?status=deleted"));
        assertEquals(2, walk("/wiki/api/v2/blogposts").size());
        // spaces take one status and, without it, give every space
        assertEquals(3, walk("/wiki/api/v2/spaces").size());
        assertEquals(List.of("10003"), walk("/wiki/api/v2/spaces?status=archived"));
        assertEquals(400, get("/wiki/api/v2/spaces?status=current&status=archived").statusCode());
    }

    @Test
    void thatAttachmentsCommentsAndSpacesTakeTheirOwnStatusesAndFormats() throws Exception {
        // attachments: current and archived by default
        assertEquals(7, walk("/wiki/api/v2/attachments?sort=-modified-date").size());
        assertEquals(List.of(), walk("/wiki/api/v2/attachments?status=trashed"));
        // a blog post has no archived status, a comment no status at all
        assertEquals(400, get("/wiki/api/v2/blogposts?status=archived").statusCode());
        assertEquals(400, get("/wiki/api/v2/footer-comments?status=current").statusCode());
        assertEquals(5, walk("/wiki/api/v2/footer-comments?sort=-modified-date").size());
        assertEquals(3, walk("/wiki/api/v2/inline-comments?sort=-modified-date").size());
        // the description of a space in the format asked for
        JsonNode space = json(get("/wiki/api/v2/spaces?description-format=plain&limit=1")).get("results").get(0);
        assertEquals("plain", space.get("description").get("plain").get("representation").asText());
        assertEquals("ENG", space.get("key").asText());
        assertFalse(space.has("version"), "a space has no version");
    }

    @Test
    void thatAListingRefusesWhatTheFilesRefuse() throws Exception {
        assertEquals(400, get("/wiki/api/v2/pages?limit=251").statusCode());
        assertEquals(400, get("/wiki/api/v2/pages?limit=0").statusCode());
        assertEquals(400, get("/wiki/api/v2/pages?limit=many").statusCode());
        assertEquals(200, get("/wiki/api/v2/pages?limit=250").statusCode());
        assertEquals(400, get("/wiki/api/v2/pages?sort=-size").statusCode());
        assertEquals(400, get("/wiki/api/v2/attachments?sort=title").statusCode());
        assertEquals(400, get("/wiki/api/v2/pages?status=any").statusCode());
        assertEquals(400, get("/wiki/api/v2/pages?body-format=export_view").statusCode(), "the listing takes storage or atlas_doc_format");
        assertEquals(400, get("/wiki/api/v2/pages?cursor=not-a-cursor").statusCode());
        assertEquals(400, get("/wiki/api/v2/pages?made-up=1").statusCode());
        assertEquals(404, get("/wiki/api/v2/whiteboards").statusCode(), "not served");
        String cursor = json(get("/wiki/api/v2/pages")).get("_links").get("next").asText();
        assertEquals(400, get(cursor.replace("/pages", "/blogposts")).statusCode(), "a cursor is for the listing that gave it");
    }

    @Test
    void thatASinglePageHasItsBodyLabelsAndPropertiesAndIsNotFoundWhenGone() throws Exception {
        JsonNode page = json(get("/wiki/api/v2/pages/300001?body-format=export_view&include-labels=true&include-properties=true"));
        assertEquals("export_view", page.get("body").get("export_view").get("representation").asText());
        assertTrue(page.get("body").get("export_view").get("value").asText().contains("toc-macro"));
        assertEquals(3, page.get("version").get("number").asInt());
        assertEquals(List.of("handbook", "engineering"), page.get("labels").get("results").findValuesAsText("name"));
        assertFalse(page.get("labels").get("meta").get("hasMore").asBoolean());
        assertEquals("editor", page.get("properties").get("results").get(0).get("key").asText());
        // at most 50 labels, and meta.hasMore says there are more
        JsonNode many = json(get("/wiki/api/v2/pages/300002?include-labels=true")).get("labels");
        assertEquals(50, many.get("results").size());
        assertTrue(many.get("meta").get("hasMore").asBoolean());
        // only what is asked for
        JsonNode plain = json(get("/wiki/api/v2/pages/300001"));
        assertFalse(plain.has("body"));
        assertFalse(plain.has("labels"));
        assertTrue(plain.has("version"));
        assertFalse(json(get("/wiki/api/v2/pages/300001?include-version=false")).has("version"));
    }

    @Test
    void thatATrashedPageNeedsItsStatusAndAPageIsNotFoundWhenGone() throws Exception {
        // a trashed page needs its status, and a blog post's enum has no archived
        assertEquals(404, get("/wiki/api/v2/pages/300012").statusCode());
        assertEquals("", get("/wiki/api/v2/pages/300012").body(), "a 404 has no content");
        assertEquals(200, get("/wiki/api/v2/pages/300012?status=trashed").statusCode());
        assertEquals(404, get("/wiki/api/v2/pages/999999").statusCode());
        assertEquals(400, get("/wiki/api/v2/pages/not-a-number").statusCode());
        assertEquals(400, get("/wiki/api/v2/pages/300001?body-format=markdown").statusCode());
        assertEquals(400, get("/wiki/api/v2/blogposts/400001?status=archived").statusCode());
        assertEquals(200, get("/wiki/api/v2/blogposts/400001?body-format=export_view").statusCode());
        ConfluenceSources.site().purge("300001");
        assertEquals(404, get("/wiki/api/v2/pages/300001").statusCode());
    }

    @Test
    void thatADownloadRedirectsToTheFileHostAndRefusesWhatV1Refuses() throws Exception {
        String download = "/wiki/rest/api/content/300001/child/attachment/att600002/download";
        HttpResponse<String> redirect = get(download + "?version=2&status=current");
        assertEquals(302, redirect.statusCode());
        String location = redirect.headers().firstValue("Location").orElseThrow();
        assertTrue(location.startsWith(ConfluenceSite.FILE_HOST + "/media/"), location);
        assertTrue(location.contains("/2?token=ft-"), location);
        // without a version, the latest
        assertTrue(get(download).headers().firstValue("Location").orElseThrow().contains("/2?token="));
        assertTrue(get(download + "?version=1").headers().firstValue("Location").orElseThrow().contains("/1?token="));
        assertEquals(400, get(download + "?version=3").statusCode(), "a version above the latest");
        assertEquals(400, get(download + "?version=0").statusCode());
        assertEquals(400, get(download + "?version=latest").statusCode());
        assertEquals(404, get("/wiki/rest/api/content/300002/child/attachment/att600002/download").statusCode(), "another container");
        assertEquals(404, get("/wiki/rest/api/content/300001/child/attachment/att699999/download").statusCode());
        // an archived attachment needs its status
        String archived = "/wiki/rest/api/content/300007/child/attachment/att600004/download";
        assertEquals(404, get(archived).statusCode());
        assertEquals(302, get(archived + "?status=archived").statusCode());
        assertEquals(302, get("/wiki/rest/api/content/400001/child/attachment/att600005/download").statusCode(), "on a blog post");
    }

    @Test
    void thatTheFileHostGivesTheBytesToTheTokenOfTheRedirectOnly() throws Exception {
        String location = get("/wiki/rest/api/content/300001/child/attachment/att600002/download").headers().firstValue("Location").orElseThrow();
        String path = location.substring(ConfluenceSite.FILE_HOST.length());
        HttpResponse<String> file = files(path);
        assertEquals(200, file.statusCode());
        assertEquals("application/pdf", file.headers().firstValue("Content-Type").orElseThrow());
        assertEquals("Simulated file handbook.pdf, version 2\n", file.body());
        assertEquals(403, files(path.replaceAll("token=.*", "token=made-up")).statusCode());
        assertEquals(403, files(path.substring(0, path.indexOf('?'))).statusCode());
        assertEquals(404, files("/media/made-up/1?token=x").statusCode());
        // a host that wants the gateway's token, which the documentation does not settle
        ConfluenceSources.files().wantsBearer(true);
        assertEquals(401, files(path).statusCode());
        assertEquals(401, files(path, "Authorization", "Bearer made-up").statusCode());
        String issued = json(issuer("/oauth/token", "application/x-www-form-urlencoded", "grant_type=client_credentials&client_id="
                + AtlassianIssuer.CLIENT_ID + "&client_secret=" + AtlassianIssuer.CLIENT_SECRET)).get("access_token").asText();
        assertEquals(200, files(path, "Authorization", "Bearer " + issued).statusCode());
        assertEquals(List.of(200, 403, 403, 404, 401, 401, 200),
                ConfluenceSources.files().seen().stream().map(ConfluenceFiles.Seen::status).toList());
    }

    @Test
    void thatARequestCostsOnePointAndOneForEachObject() throws Exception {
        assertEquals(0, ConfluenceSources.points().total());
        get("/wiki/api/v2/pages?limit=3");
        assertEquals(1 + 3, ConfluenceSources.points().total());
        get("/wiki/api/v2/pages/300001");
        assertEquals(4 + 2, ConfluenceSources.points().total());
        get("/wiki/rest/api/content/300001/child/attachment/att600001/download");
        assertEquals(6 + 2, ConfluenceSources.points().total());
        get("/wiki/api/v2/pages/999999");
        assertEquals(8 + 1, ConfluenceSources.points().total());
        gateway("/wiki/api/v2/pages");
        assertEquals(9, ConfluenceSources.points().total(), "a request without a token costs nothing");
    }

    @Test
    void thatARequestOverThePoolIsRefusedUntilTheNextHour() throws Exception {
        Instant nearTheEnd = Instant.parse("2026-12-10T11:59:50Z");
        ConfluenceSources.clock().set(nearTheEnd);
        ConfluenceSources.points().budget(6);
        assertEquals(200, get("/wiki/api/v2/pages?limit=3").statusCode());
        HttpResponse<String> refused = get("/wiki/api/v2/pages?limit=3");
        assertEquals(429, refused.statusCode());
        long wait = Long.parseLong(refused.headers().firstValue("Retry-After").orElseThrow());
        assertTrue(wait >= 8 && wait <= 10, "seconds to the top of the hour, was " + wait);
        assertEquals("6", refused.headers().firstValue("X-RateLimit-Limit").orElseThrow());
        assertEquals("0", refused.headers().firstValue("X-RateLimit-Remaining").orElseThrow());
        assertNotNull(refused.headers().firstValue("X-RateLimit-Reset").orElseThrow());
        assertNotNull(refused.headers().firstValue("RateLimit-Reason").orElseThrow());
        // every request is refused until the hour ends, a cheap one too
        assertEquals(429, get("/wiki/api/v2/pages/999999").statusCode());
        assertEquals(2, ConfluenceSources.confluence().refusals());
        ConfluenceSources.clock().set(Instant.parse("2026-12-10T12:00:01Z"));
        assertEquals(200, get("/wiki/api/v2/pages?limit=3").statusCode());
    }

    @Test
    void thatTheSiteChangesAsATestSaysAndAListingFollows() throws Exception {
        ConfluenceSources.clock().set(Instant.parse("2026-12-10T08:00:00Z"));
        ConfluenceSite site = ConfluenceSources.site();
        site.edit("300004", "A new text.");
        JsonNode first = json(get("/wiki/api/v2/pages?sort=-modified-date&body-format=storage&limit=1")).get("results").get(0);
        assertEquals("300004", first.get("id").asText());
        assertEquals(2, first.get("version").get("number").asInt());
        assertTrue(first.get("version").get("createdAt").asText().startsWith("2026-12-10T08:00:0"), first.toString());
        assertEquals("<p>A new text.</p>", first.get("body").get("storage").get("value").asText());
        // a status change leaves the modified date, as Atlassian does not say it does not
        site.status("300005", "trashed");
        assertEquals("300004", json(get("/wiki/api/v2/pages?sort=-modified-date&limit=1")).get("results").get(0).get("id").asText());
        assertFalse(walk("/wiki/api/v2/pages").contains("300005"));
        assertTrue(walk("/wiki/api/v2/pages?status=trashed").contains("300005"));
        site.statusChangesModifiedDate(true);
        site.status("300005", "current");
        assertEquals("300005", json(get("/wiki/api/v2/pages?sort=-modified-date&limit=1")).get("results").get(0).get("id").asText());
        // a new version of an attachment, a new comment, a renamed space
        site.replaceFile("att600001");
        assertEquals("att600001", json(get("/wiki/api/v2/attachments?sort=-modified-date&limit=1")).get("results").get(0).get("id").asText());
        assertEquals(2, json(get("/wiki/api/v2/attachments?sort=-modified-date&limit=1")).get("results").get(0).get("version").get("number").asInt());
        site.addFooterComment("500009", "300001", "A late word.");
        assertEquals("500009", json(get("/wiki/api/v2/footer-comments?sort=-modified-date&limit=1")).get("results").get(0).get("id").asText());
        site.renameSpace("HR", "People");
        assertEquals("People", json(get("/wiki/api/v2/spaces?sort=key&limit=2")).get("results").get(1).get("name").asText());
        // the site is made again
        ConfluenceSources.reset();
        assertEquals("300007", json(get("/wiki/api/v2/pages?sort=-modified-date&limit=1")).get("results").get(0).get("id").asText());
    }

    @Test
    void thatTheIssuerServesItsMetadataAndOnlyItsClient() throws Exception {
        HttpResponse<String> metadata = issuer("/.well-known/oauth-authorization-server", null, null);
        assertEquals(200, metadata.statusCode());
        JsonNode document = json(metadata);
        assertEquals("https://auth.atlassian.com", document.get("issuer").asText());
        assertEquals("https://auth.atlassian.com/oauth/token", document.get("token_endpoint").asText());
        assertTrue(contains(document.get("grant_types_supported"), "client_credentials"));
        assertTrue(contains(document.get("token_endpoint_auth_methods_supported"), "client_secret_basic"));
        assertTrue(contains(document.get("token_endpoint_auth_methods_supported"), "client_secret_post"));

        String form = "application/x-www-form-urlencoded";
        String basic = "Basic " + Base64.getEncoder().encodeToString((URLEncoder.encode(AtlassianIssuer.CLIENT_ID, StandardCharsets.UTF_8)
                + ":" + URLEncoder.encode(AtlassianIssuer.CLIENT_SECRET, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> byBasic = issuer("/oauth/token", form, "grant_type=client_credentials", "Authorization", basic);
        assertEquals(200, byBasic.statusCode());
        JsonNode token = json(byBasic);
        assertEquals("Bearer", token.get("token_type").asText());
        assertEquals(3600, token.get("expires_in").asInt());
        assertTrue(token.get("scope").asText().contains("read:page:confluence"));
        HttpResponse<String> byForm = issuer("/oauth/token", form, "grant_type=client_credentials&client_id=" + AtlassianIssuer.CLIENT_ID
                + "&client_secret=" + AtlassianIssuer.CLIENT_SECRET);
        assertEquals(200, byForm.statusCode());
        assertEquals(2, ConfluenceSources.issuer().issued());
        // a wrong secret is 401, another grant 400, a scripted failure comes first
        assertEquals(401, issuer("/oauth/token", form, "grant_type=client_credentials&client_id=" + AtlassianIssuer.CLIENT_ID
                + "&client_secret=wrong").statusCode());
        assertEquals(400, issuer("/oauth/token", form, "grant_type=password&client_id=" + AtlassianIssuer.CLIENT_ID
                + "&client_secret=" + AtlassianIssuer.CLIENT_SECRET).statusCode());
        ConfluenceSources.issuer().answerNext(503, 1);
        assertEquals(503, issuer("/oauth/token", form, "grant_type=client_credentials", "Authorization", basic).statusCode());
        assertEquals(200, issuer("/oauth/token", form, "grant_type=client_credentials", "Authorization", basic).statusCode());
        assertEquals(404, issuer("/.well-known/openid-configuration", null, null).statusCode());
    }

    static boolean contains(JsonNode array, String value) {
        for (JsonNode element : array) {
            if (value.equals(element.asText())) {
                return true;
            }
        }
        return false;
    }
}
