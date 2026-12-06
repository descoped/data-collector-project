package io.descoped.dc.samples.query;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServerExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code GET /language/<feature>/<version>} answers with the document of the version the server has whenever that
 * version reads the one asked for, as conformance reads a {@code uses} line: the sample query language
 * {@link LinesLanguage}, registered in this module's test resources as a deployment registers its own, is at
 * {@code 1.2}, so {@code /language/lines/1}, {@code 1.0}, {@code 1.1} and {@code 1.2} give its {@code 1.2} document, and
 * {@code 1.3} and {@code 2} are not found, with the list; the sample provider of signers has its document too. The
 * test is here, on the class path, because the server's own tests are patched into its named module, where the service
 * loader does not read {@code META-INF/services}.
 */
@ExtendWith(TestServerExtension.class)
class LanguageEndpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Inject
    TestClient client;

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void thatAnEarlierMinorGivesTheDocumentOfTheVersionTheServerHas() {
        String document = FeatureDocument.json(LanguageFeatures.installed().find("lines").orElseThrow());
        for (String version : List.of("1", "1.0", "1.1", "1.2")) {
            String answer = client.get("/language/lines/" + version).expect200Ok().body();
            assertEquals(document, answer, version);
            assertEquals("1.2", json(answer).get("version").asText(), version);
        }
    }

    @Test
    void thatALaterMinorOrAnotherMajorIsNotFoundWithTheList() {
        for (String version : List.of("1.3", "2", "0")) {
            JsonNode answer = json(client.get("/language/lines/" + version).expect404NotFound().body());
            List<String> listed = new ArrayList<>();
            answer.get("features").forEach(feature -> listed.add(feature.get("feature").asText() + " "
                    + feature.get("version").asText() + " " + feature.get("document").asText()));
            assertTrue(listed.contains("lines 1.2 /language/lines/1.2"), listed::toString);
            assertTrue(listed.contains("sign 1 /language/sign/1"), listed::toString);
            assertTrue(listed.contains("hmac 1 /language/hmac/1"), listed::toString);
            assertTrue(listed.contains("files 1 /language/files/1"), listed::toString);
            assertTrue(listed.indexOf("hmac 1 /language/hmac/1") < listed.indexOf("files 1 /language/files/1"),
                    "the fetchers after the signers: " + listed);
        }
    }

    // a provider of signers has its document at its version, as every feature has
    @Test
    void thatAProviderOfSignersHasItsDocument() {
        String document = FeatureDocument.json(LanguageFeatures.installed().find("hmac").orElseThrow());
        assertEquals(document, client.get("/language/hmac/1").expect200Ok().body());
        assertEquals("signers", json(document).get("kind").asText());
    }

    // a fetcher has its document at its version, as every feature has
    @Test
    void thatAFetcherHasItsDocument() {
        String document = FeatureDocument.json(LanguageFeatures.installed().find("files").orElseThrow());
        assertEquals(document, client.get("/language/files/1").expect200Ok().body());
        assertEquals("fetcher", json(document).get("kind").asText());
    }
}
