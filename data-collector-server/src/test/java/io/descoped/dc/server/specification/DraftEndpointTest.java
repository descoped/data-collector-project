package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code /specifications/draft}, with the API document readers the server ships: the readers, the resources of a
 * document, a draft of some of them, and each refusal with the reader's words and none of the document's.
 */
class DraftEndpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DRAFT = "/specifications/draft";
    private static final String MARKER = "s3cr3t-of-the-document";
    private static final String DOCUMENT = """
            {"openapi": "3.0.3", "info": {"title": "Things", "version": "1", "description": "%s"},
             "servers": [{"url": "https://things.example.test/api"}],
             "paths": {"/things": {"get": {"responses": {"200": {"description": "Things",
               "content": {"application/json": {"schema": {"type": "array",
                 "items": {"type": "object", "properties": {"id": {"type": "string"}}}}}}}}}}}}
            """;

    private static TestServer server;
    private static TestClient client;

    @BeforeAll
    static void start() {
        server = TestServer.create(DynamicConfiguration.builder().values(Map.of(
                "data.collector.content.store", "rawdata",
                "rawdata.client.provider", "memory",
                "data.collector.server.host", "127.0.0.1",
                "data.collector.lmdb.directory", "./target/test-server")).build());
        server.start();
        client = TestClient.create(server);
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    private static JsonNode json(ResponseHelper<String> response) {
        try {
            return JSON.readTree(response.body());
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    // a refusal: its status, its message, and nothing of the document
    private static String refused(int status, String query, String body) {
        ResponseHelper<String> response = client.post(DRAFT + query, body);
        assertEquals(status, response.response().statusCode(), response.body());
        assertFalse(response.body().contains(MARKER), response.body());
        return json(response).get("message").asText();
    }

    @Test
    @Timeout(60)
    void thatTheReadersAreListed() {
        List<String> names = new ArrayList<>();
        json(client.get(DRAFT).expect200Ok()).get("readers").forEach(reader -> {
            names.add(reader.get("name").asText());
            assertFalse(reader.get("title").asText().isBlank());
        });
        assertEquals(List.of("odata", "openapi"), names);
    }

    @Test
    @Timeout(60)
    void thatADocumentIsListedAndDrafted() {
        String document = DOCUMENT.formatted("described");
        JsonNode listed = json(client.post(DRAFT, document).expect200Ok());
        assertEquals("openapi", listed.get("reader").asText());
        assertEquals("[\"/things\"]", listed.get("resources").toString());

        JsonNode drafted = json(client.post(DRAFT + "?reader=openapi&resource=%2Fthings&id=THINGS&topic=my-things"
                + "&service=https%3A%2F%2Fother.example.test", document).expect200Ok());
        String text = drafted.get("text").asText();
        assertTrue(text.contains("\nspecification THINGS "), text);
        assertTrue(text.contains("topic \"my-things\""), text);
        assertTrue(text.contains("https://other.example.test"), text);
        assertTrue(drafted.get("warnings").isArray(), drafted::toString);
        drafted.get("diagnostics").forEach(diagnostic ->
                assertNotEquals("ERROR", diagnostic.get("severity").asText(), diagnostic::toString));
    }

    @Test
    @Timeout(60)
    void thatARefusalHasTheReadersWordsAlone() {
        String document = DOCUMENT.formatted(MARKER);
        assertTrue(refused(400, "", MARKER + " is no API document")
                .startsWith("No API document reader recognizes the document"));
        assertTrue(refused(400, "?reader=none", document).startsWith("No API document reader has this name"));
        assertFalse(refused(400, "?resource=%2Fnothing", document).isBlank());
        assertFalse(refused(400, "?reader=odata", document).isBlank());
        assertTrue(refused(400, "?id=a%20b", document).startsWith("id is a name"));
        assertEquals("topic is blank", refused(400, "?topic=%20", document));
        assertEquals("Give the query parameter 'id' once", refused(400, "?id=a&id=b", document));
        assertTrue(refused(400, "?other=1", document).startsWith("The query parameters of a draft"));
    }
}
