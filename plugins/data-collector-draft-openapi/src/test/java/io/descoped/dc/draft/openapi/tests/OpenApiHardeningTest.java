package io.descoped.dc.draft.openapi.tests;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The reader against hostile documents, each refused with its code and its place, never its text: YAML's billion
 * laughs and an anchor alone, a key twice in JSON and in YAML, a document nested too deep, a reference to another
 * document (left out of the resources, refused when drafted, never fetched) and a ring of references; a large YAML
 * document, past SnakeYAML's own bound of 3 MB, is read; and a name with a character that does not show never reaches
 * an outline or the list of resources.
 */
class OpenApiHardeningTest {

    private static final String HEAD = "openapi: 3.1.0\ninfo: {title: t, version: '1'}\n";
    private static final String LISTING = "    get:\n      responses:\n        '200':\n          description: d\n"
            + "          content:\n            application/json:\n              schema:\n";

    @Test
    @Timeout(10)
    void theBillionLaughsAreRefusedAtTheirFirstAnchor() {
        StringBuilder laughs = new StringBuilder(HEAD).append("paths: {}\nx-0: &l0 [lol, lol, lol, lol]\n");
        for (int i = 1; i < 10; i++) {
            laughs.append("x-").append(i).append(": &l").append(i).append(" [");
            laughs.append(("*l" + (i - 1) + ", ").repeat(9)).append("*l").append(i - 1).append("]\n");
        }
        assertRefused("openapi.alias at line 4,", laughs.toString());
    }

    @Test
    void anAnchorAloneIsRefused() {
        assertRefused("openapi.alias at line 3,", HEAD + "paths: &p {}\n");
    }

    @Test
    void aKeyTwiceIsRefusedInJsonAndInYaml() {
        assertRefused("openapi.duplicate-key at line 1,",
                "{\"openapi\":\"3.1.0\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":{},\"paths\":{}}");
        assertRefused("openapi.duplicate-key at line 4,", HEAD + "paths: {}\npaths: {}\n");
    }

    @Test
    void aDocumentNestedTooDeepIsRefused() {
        assertRefused("openapi.too-deep at line 1,", "{\"openapi\":\"3.1.0\",\"x\":" + "{\"a\":".repeat(64) + "1"
                + "}".repeat(64) + "}");
    }

    @Test
    void sixtyFourDeepIsRead() throws ApiDocumentException {
        String deep = "{\"openapi\":\"3.1.0\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":{},\"x\":"
                + "[".repeat(63) + "]".repeat(63) + "}";
        assertEquals(List.of(), OpenApi.reader().resources(document(deep)));
    }

    @Test
    void swaggerAndOtherVersionsAreRefusedByTheirCode() {
        assertRefused("openapi.version at #/swagger:", "{\"swagger\":\"2.0\",\"info\":{},\"paths\":{}}");
        assertRefused("openapi.version at #/openapi:", "openapi: 3.2.0\npaths: {}\n");
        assertRefused("openapi.more-documents at line ", HEAD + "paths: {}\n---\nx: 1\n");
    }

    @Test
    void aReferenceToAnotherDocumentIsLeftOutAndRefusedWhenDrafted() throws ApiDocumentException {
        ApiDocument document = document(HEAD + "paths:\n  /remote:\n" + LISTING
                + "                $ref: 'https://schemas.example.test/things.json#/Things'\n"
                + "  /local:\n" + LISTING + "                $ref: '#/components/schemas/Things'\n"
                + "components:\n  schemas:\n    Things: {type: array, items: {type: object}}\n");
        assertEquals(List.of("/local"), OpenApi.reader().resources(document));
        ApiDocumentException refused = assertThrows(ApiDocumentException.class,
                () -> OpenApi.reader().read(document, List.of("/remote")));
        assertTrue(refused.getMessage().startsWith("openapi.remote-reference at #/paths/~1remote/get/responses/200"
                + "/content/application~1json/schema/$ref: "), refused::getMessage);
        assertFalse(refused.getMessage().contains("schemas.example.test"), refused::getMessage);
    }

    @Test
    void aRingOfReferencesIsRefused() {
        ApiDocument document = document(HEAD + "paths:\n  /ring:\n" + LISTING
                + "                $ref: '#/components/schemas/A'\n"
                + "components:\n  schemas:\n    A: {$ref: '#/components/schemas/B'}\n"
                + "    B: {$ref: '#/components/schemas/A'}\n");
        ApiDocumentException refused = assertThrows(ApiDocumentException.class,
                () -> OpenApi.reader().read(document, List.of("/ring")));
        assertTrue(refused.getMessage().startsWith("openapi.reference at "), refused::getMessage);
    }

    @Test
    void aLargeYamlDocumentIsRead() throws ApiDocumentException {
        StringBuilder large = new StringBuilder(HEAD).append("paths:\n  /things:\n").append(LISTING)
                .append("                type: array\n                items: {type: object}\nx-padding:\n");
        String line = "  - " + "a".repeat(100) + "\n";
        while (large.length() < 4 * 1024 * 1024) {
            large.append(line);
        }
        assertEquals(List.of("/things"), OpenApi.reader().resources(document(large.toString())));
    }

    @Test
    void aNameThatDoesNotShowNeverReachesAnOutline() throws ApiDocumentException {
        String hidden = "\\u202e";
        String json = "{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"a" + hidden + "b\",\"version\":\"1\"},"
                + "\"paths\":{\"/bad" + "\\u0007" + "\":" + things("") + ",\"/things\":"
                + things(",\"parameters\":[{\"name\":\"state\",\"in\":\"query\",\"schema\":{\"type\":\"string\","
                + "\"enum\":[\"open\",\"x" + hidden + "y\"]}},{\"name\":\"q" + hidden + "\",\"in\":\"query\"}]")
                + "}}";
        ApiDocument document = new ApiDocument("hidden.json", json.getBytes(StandardCharsets.UTF_8), null);
        assertEquals(List.of("/things"), OpenApi.reader().resources(document));
        ApiOutline outline = OpenApi.reader().read(document, List.of("/things"));
        assertEquals("an API", outline.title());
        Resource things = outline.resources().getFirst();
        assertEquals(1, things.unset().size(), things.unset()::toString);
        assertEquals(List.of("open"), things.unset().getFirst().values());
        assertNull(outline.serviceRoot());
        ApiDocumentException refused = assertThrows(ApiDocumentException.class,
                () -> OpenApi.reader().read(document, List.of("/bad\u0007")));
        assertFalse(refused.getMessage().contains("\u0007"), refused::getMessage);
    }

    // a get of a list of objects with an id, with more of the operation
    private static String things(String more) {
        return "{\"get\":{\"responses\":{\"200\":{\"description\":\"d\",\"content\":{\"application/json\":{\"schema\":"
                + "{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{\"id\":{\"type\":\"string\"}}}}"
                + "}}}}" + more + "}}";
    }

    private static ApiDocument document(String text) {
        return new ApiDocument("test.doc", text.getBytes(StandardCharsets.UTF_8), null);
    }

    private static void assertRefused(String start, String text) {
        ApiDocument document = document(text);
        ApiDocumentException refused = assertThrows(ApiDocumentException.class,
                () -> OpenApi.reader().resources(document));
        assertTrue(refused.getMessage().startsWith(start), refused::getMessage);
        assertNull(refused.getCause());
    }
}
