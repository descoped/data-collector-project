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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code POST /specifications/outline}: what a text declares, also a text that is still being written.
 */
class OutlineEndpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String TEXT = """
            // a comment with a { brace
            specification Orders "The \\"orders\\"" {
              uses api 1, jq 1, crawl 1
              topic "orders"
              parameter first = 3
              parameter region = "north"
              parameter all = false
              parameter token = secret 'acme.token'
              parameter at = setting 'acme.at'
              source "https://api.example.com"

              feed changes(kind,
                           state) "/changes?c=${c}" {
                start c = get "/cursor" jq '.c'
                items jq '.changes[]' key jq '.id' {
                  store change
                }
                next c = jq '.next'
                carry c = jq '.last'
              }

              feed pages "/orders?page=${page}" {
                start page = 1
                items jq '.orders[]' key jq '.id' {
                  process "check"
                }
                next page = jq '.next'
              }

              post dump "/dump" {
                items json-items key jq '.id' {
                  store entry
                }
              }

              crawl site "https://www.example.com/" {
                within "https://www.example.com/"
                follow links to depth 1
              }
            }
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

    private static JsonNode outline(String text) {
        ResponseHelper<String> response = client.post("/specifications/outline", text);
        assertEquals(200, response.response().statusCode(), response.body());
        try {
            return JSON.readTree(response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void assertJson(String expected, JsonNode actual) throws IOException {
        assertEquals(JSON.readTree(expected).toPrettyString(), actual.toPrettyString());
    }

    @Test
    void thatItGivesWhatATextDeclaresWithItsLines() throws IOException {
        JsonNode outline = outline(TEXT);

        assertTrue(outline.get("complete").asBoolean(), outline.toString());
        assertEquals("Orders", outline.get("id").asText());
        assertEquals("The \"orders\"", outline.get("name").asText());
        assertEquals("orders", outline.get("topic").asText());
        assertJson("""
                [{"feature":"api","version":"1"},{"feature":"jq","version":"1"},{"feature":"crawl","version":"1"}]
                """, outline.get("uses"));
        assertJson("""
                [{"name":"first","type":"integer","default":3,"line":5},
                 {"name":"region","type":"string","default":"north","line":6},
                 {"name":"all","type":"boolean","default":false,"line":7},
                 {"name":"token","type":"secret","default":"secret 'acme.token'","line":8},
                 {"name":"at","type":"setting","default":"setting 'acme.at'","line":9}]
                """, outline.get("parameters"));
        assertJson("""
                [{"id":"changes","kind":"feed","connector":null,"parameters":["kind","state"],
                  "paging":{"name":"c","type":"request","default":null},
                  "carries":true,"items-file":false,"process":false,"line":12},
                 {"id":"pages","kind":"feed","connector":null,"parameters":[],
                  "paging":{"name":"page","type":"integer","default":1},
                  "carries":false,"items-file":false,"process":true,"line":22},
                 {"id":"dump","kind":"post","connector":null,"parameters":[],"paging":null,
                  "carries":false,"items-file":true,"process":false,"line":30},
                 {"id":"site","kind":"crawl","connector":null,"parameters":[],"paging":null,
                  "carries":false,"items-file":false,"process":false,"line":36}]
                """, outline.get("functions"));
    }

    @Test
    void thatAConnectorOfTheServerIsNamed() {
        JsonNode function = outline("""
                specification Sites "sites" {
                  uses api 1, sharepoint 1
                  topic "sites"
                  sharepoint sites {
                    sites all
                  }
                }
                """).get("functions").get(0);

        assertEquals("connector", function.get("kind").asText());
        assertEquals("sharepoint", function.get("connector").asText());
    }

    @Test
    void thatATextStillBeingWrittenHasTheOutlineOfWhatCouldBeRead() {
        for (int end = 0; end < TEXT.length(); end++) {
            JsonNode outline = SpecificationOutline.of(TEXT.substring(0, end));
            // the text is whole once its last brace is there
            if (end < TEXT.stripTrailing().length()) {
                assertFalse(outline.get("complete").asBoolean(), "after " + end + " characters");
            }
        }
        JsonNode outline = outline(TEXT.substring(0, TEXT.indexOf("next page")));
        assertFalse(outline.get("complete").asBoolean());
        assertEquals("Orders", outline.get("id").asText());
        assertEquals("changes", outline.get("functions").get(0).get("id").asText());
        assertEquals("pages", outline.get("functions").get(1).get("id").asText());
    }

    @Test
    void thatOutlineIsNoNameOfAStoredSpecification() {
        assertFalse(StoredSpecifications.isName("outline"));
        assertEquals(400, client.get("/specifications/outline").response().statusCode());
    }
}
