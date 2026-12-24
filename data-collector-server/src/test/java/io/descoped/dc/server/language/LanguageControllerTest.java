package io.descoped.dc.server.language;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.language.FeatureDocuments;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code GET /language} lists the features of the language the server has, each with its version and the path of
 * its document, and {@code GET /language/<feature>/<version>} gives the document; a feature or a version it does not
 * have is 404 with the list. Both are authenticated as every endpoint is.
 */
@ExtendWith(TestServerExtension.class)
class LanguageControllerTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> listed(JsonNode answer) {
        List<String> listed = new ArrayList<>();
        answer.get("features").forEach(feature -> listed.add(feature.get("feature").asText() + " "
                + feature.get("version").asText() + " " + feature.get("kind").asText() + " "
                + feature.get("document").asText()));
        return listed;
    }

    // the features of the server: the core, its domains (api, auth), its query languages, its function providers
    // its fetchers and its connectors, in that order
    private static final List<String> FEATURES = List.of(
            "core 1 core /language/core/1",
            "api 1 domain /language/api/1",
            "crawl 1 domain /language/crawl/1",
            "journey 1 domain /language/journey/1",
            "auth 1 domain /language/auth/1",
            "css 1 query-language /language/css/1",
            "jq 1 query-language /language/jq/1",
            "regex 1 query-language /language/regex/1",
            "xpath 1 query-language /language/xpath/1",
            "browser 1 fetcher /language/browser/1",
            "sharepoint 1 connector /language/sharepoint/1");

    @Test
    void thatTheFeaturesOfTheServerAreListed() {
        assertEquals(FEATURES, listed(json(client.get("/language").expect200Ok().body())));
        assertEquals(FEATURES, listed(json(client.get("/language/").expect200Ok().body())));
    }

    @Test
    void thatEachFeatureGivesItsDocument() {
        for (Feature feature : LanguageFeatures.installed().features()) {
            String document = client.get("/language/" + feature.name() + "/" + feature.version().written())
                    .expect200Ok().body();
            assertEquals(FeatureDocument.json(feature), document);
            assertEquals(List.of(), FeatureDocuments.schema().errors(document), feature.use());
        }
        // a version is the same written with its minor
        assertEquals(FeatureDocument.json(LanguageFeatures.installed().find("api").orElseThrow()),
                client.get("/language/api/1.0").expect200Ok().body());
    }

    // a later minor or another major of a feature the server has is one it does not read; which earlier minor a
    // server at 1.2 answers is held by LanguageFeaturesTest, with a provider at 1.2, as the server finds it
    @Test
    void thatAFeatureOrAVersionTheServerDoesNotReadIsNotFoundWithTheList() {
        for (String path : List.of("/language/api/2", "/language/api/1.1", "/language/crawl/2", "/language/browse/1",
                "/language/api", "/language/api/one", "/language/api/1/words", "/language/sign/1")) {
            JsonNode answer = json(client.get(path).expect404NotFound().body());
            assertEquals(FEATURES, listed(answer), path);
            assertTrue(answer.get("message").asText().startsWith("This server has no feature with that name and a"
                    + " version compatible with the requested one"), path);
        }
    }

    @Test
    void thatAnotherMethodIsABadRequest() {
        assertEquals(400, client.post("/language").response().statusCode());
        assertEquals(400, client.delete("/language/api/1").response().statusCode());
    }

    @Test
    void thatTheLanguageIsAuthenticated() throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server.testURL("/language/api/1"))).GET();

            HttpResponse<String> without = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> wrong = http.send(request.header("Authorization", "Bearer wrong-token").build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(401, without.statusCode());
            assertEquals("", without.body());
            assertEquals(401, wrong.statusCode());
            assertEquals("", wrong.body());
        }
    }
}
