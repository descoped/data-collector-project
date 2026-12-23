package io.descoped.dc.apidoc.openapi.tests;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentException;
import io.descoped.dc.api.draft.ApiOutline;
import io.descoped.dc.api.draft.ApiOutline.ServerVariable;
import io.descoped.dc.api.draft.Found;
import io.descoped.dc.api.draft.Paging;
import io.descoped.dc.api.draft.Resource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a made-up document's resources are, and what the reader refuses of it: a path is a resource when its
 * {@code get}'s first 2xx response gives JSON of a list, by its type or by its {@code items} or {@code properties};
 * a path without a {@code get}, or no path named, is refused; an answer of more lists takes the first; the service is
 * the first server only when a draft can hold it; and a reference within the document that is no JSON pointer, or
 * points at nothing, is refused at its place, a name of the place that is not a plain one shown as {@code *}; a
 * document of no version, of nothing, or with a number longer than the parser reads is refused by its code; and JSON
 * after a byte order mark is read as JSON.
 */
class OpenApiResourcesTest {

    private static final String HEAD = "openapi: 3.1.0\ninfo: {title: Resources, version: '1'}\n";
    private static final String LIST = "{type: array, items: {type: object, properties: {id: {type: string}}}}";

    @Test
    void aResourceIsAGetWhoseFirstSuccessGivesJsonOfAList() throws ApiDocumentException {
        ApiDocument document = OpenApi.text(HEAD + "paths:\n"
                + "  /posted: {post: " + answer("200", "application/json", LIST) + "}\n"
                + "  /unanswered: {get: {summary: s}}\n"
                + "  /defaulted: {get: " + answer("default", "application/json", LIST) + "}\n"
                + "  /ranged: {get: " + answer("2XX", "application/json", LIST) + "}\n"
                + "  /tabled: {get: " + answer("200", "text/csv", LIST) + "}\n"
                + "  /anything: {get: " + answer("200", "'*/*'", LIST) + "}\n"
                + "  /vendor: {get: " + answer("200", "application/vnd.example+json; charset=utf-8", LIST) + "}\n"
                + "  /empty: {get: {responses: {'200': {description: d}}}}\n"
                + "  /text: {get: " + answer("200", "application/json", "{type: string}") + "}\n"
                + "  /untyped: {get: " + answer("200", "application/json", "{items: {properties: {id: {}}}}")
                + "}\n"
                + "  /wrapped: {get: " + answer("200", "application/json", "{properties: {rows: {items: {}}}}")
                + "}\n"
                + "  /bare: {get: " + answer("200", "application/json", "{type: array}") + "}\n"
                + "  /: {get: " + answer("200", "application/json", LIST) + "}\n");
        assertEquals(List.of("/ranged", "/anything", "/vendor", "/untyped", "/wrapped", "/bare", "/"),
                OpenApi.reader().resources(document));
        ApiOutline outline = OpenApi.reader().read(document, List.of("/untyped", "/wrapped", "/bare", "/"));
        assertEquals(List.of(List.of(), List.of("rows"), List.of(), List.of()),
                outline.resources().stream().map(each -> each.items().split()).toList());
        // the root's resource is named items, as a path with no name of its own
        assertEquals(List.of("untyped", "wrapped", "bare", "items"), outline.resources().stream()
                .map(Resource::name).toList());
        // items of no schema have no key the reader could name
        assertEquals(List.of(List.of(List.of("id")), List.of(), List.of(), List.of(List.of("id"))),
                outline.resources().stream().map(each -> each.items().key()).toList());
        assertRefused("openapi.resource: /posted is not a path of the document with a get",
                () -> OpenApi.reader().read(document, List.of("/posted")));
        assertRefused("openapi.resource: /missing is not a path of the document with a get",
                () -> OpenApi.reader().read(document, List.of("/missing")));
        assertRefused("openapi.resource at #/paths/~1text/get: the response of GET /text contains no list",
                () -> OpenApi.reader().read(document, List.of("/text")));
        assertRefused("openapi.resource: no resource is named",
                () -> OpenApi.reader().read(document, List.of()));
    }

    @Test
    void aDocumentWithoutPathsHasNoResource() throws ApiDocumentException {
        ApiDocument document = OpenApi.text(HEAD + "components: {}\n");
        assertEquals(List.of(), OpenApi.reader().resources(document));
        assertRefused("openapi.resource: /things is not a path of the document with a get",
                () -> OpenApi.reader().read(document, List.of("/things")));
    }

    @Test
    void anAnswerOfMoreListsTakesTheFirst() throws ApiDocumentException {
        StringBuilder lists = new StringBuilder();
        for (String name : List.of("entries", "b1", "b2", "b3", "b4", "b5", "b6")) {
            lists.append(name).append(": ").append(LIST).append(", ");
        }
        ApiDocument document = OpenApi.text(HEAD + "paths:\n  /categories: {get: " + answer("200",
                "application/json", "{type: object, properties: {" + lists + "total: {type: integer}}}") + "}\n"
                + "  /boxes: {get: " + answer("200", "application/json", LIST) + "}\n");
        List<Resource> resources = OpenApi.reader().read(document, List.of("/categories", "/boxes")).resources();
        Resource categories = resources.getFirst();
        assertEquals(List.of("category", "box"), resources.stream().map(each -> each.items().name()).toList());
        assertEquals(List.of("entries"), categories.items().split());
        assertTrue(categories.notes().contains("The response contains several lists: b1, b2, b3, b4, b5 and 1 more. The"
                + " draft takes the first, entries."), categories.notes()::toString);
    }

    @Test
    void theServiceIsTheFirstServerWhenADraftCanHoldIt() throws ApiDocumentException {
        ApiOutline relative = outline("servers: [{url: /api/v1}]\n");
        assertNull(relative.serviceRoot());
        assertTrue(relative.notes().contains("The document's first server is a path from where the document is"
                + " served: give the service's root when you draft (--service), with that path."),
                relative.notes()::toString);

        ApiOutline undeclared = outline("servers: [{url: 'https://{region}.example.test'}]\n");
        assertNull(undeclared.serviceRoot());
        assertTrue(undeclared.notes().contains("A variable of the document's first server cannot be in a draft:"
                + " give the service's root when you draft (--service)."), undeclared.notes()::toString);

        ApiOutline twice = outline("""
                servers:
                  - url: 'https://{region}.example.test/{region}'
                    variables: {region: {default: eu, enum: [eu, us]}}
                """);
        assertEquals("https://{region}.example.test/{region}", twice.serviceRoot());
        assertEquals(List.of(new ServerVariable("region", "eu", List.of("eu", "us"))), twice.variables());

        ApiOutline unset = outline("""
                servers:
                  - url: 'https://{region}.example.test'
                    variables: {region: {default: ''}}
                """);
        assertNull(unset.serviceRoot());
        assertTrue(unset.notes().contains("A variable of the document's first server cannot be in a draft:"
                + " give the service's root when you draft (--service)."), unset.notes()::toString);

        ApiOutline hidden = outline("servers: [{url: \"https://example.test/\\a\"}]\n");
        assertNull(hidden.serviceRoot());
        assertTrue(hidden.notes().contains("The document's first server cannot be in a draft: give the service's"
                + " root when you draft (--service)."), hidden.notes()::toString);

        ApiOutline untitled = OpenApi.reader().read(OpenApi.text("openapi: 3.0.3\npaths:\n  /things: {get: "
                + answer("200", "application/json", LIST) + "}\n"), List.of("/things"));
        assertEquals("an API", untitled.title());
        assertTrue(untitled.notes().contains("The document names no server: give the service's root when you draft"
                + " (--service)."), untitled.notes()::toString);
    }

    @Test
    void aReferenceWithinTheDocumentIsFollowedOrRefusedAtItsPlace() throws ApiDocumentException {
        ApiDocument document = OpenApi.text(HEAD + "paths:\n"
                + "  /indexed: {get: " + answer("200", "application/json", ref("#/components/x-lists/0")) + "}\n"
                + "  /parameterized:\n    get:\n"
                + "      parameters: [{$ref: '#/components/parameters/Page'}]\n"
                + "      responses: {'200': {$ref: '#/components/responses/Things'}}\n"
                + "  /missing: {get: " + answer("200", "application/json", ref("#/components/schemas/Missing"))
                + "}\n"
                + "  /past: {get: " + answer("200", "application/json", ref("#/components/x-lists/9")) + "}\n"
                + "  /named: {get: " + answer("200", "application/json", ref("#/components/x-lists/first")) + "}\n"
                + "  /through: {get: " + answer("200", "application/json", ref("#/info/title/x")) + "}\n"
                + "  /unpointed: {get: " + answer("200", "application/json", ref("#components/schemas/Things"))
                + "}\n"
                + "  /undecoded: {get: " + answer("200", "application/json", ref("#/components/%zz"))
                + "}\n"
                + "  /odd things: {get: " + answer("200", "application/json", ref("#/components/schemas/None"))
                + "}\n"
                + "components:\n"
                + "  x-lists: [" + LIST + "]\n"
                + "  parameters:\n    Page: {name: page, in: query, schema: {type: integer, minimum: 1}}\n"
                + "  responses:\n    Things: {description: d, content: {application/json: {schema: "
                + ref("#/components/x-lists/0") + "}}}\n");
        assertEquals(List.of("/indexed", "/parameterized"), OpenApi.reader().resources(document));
        Resource parameterized = OpenApi.reader().read(document, List.of("/parameterized")).resources().getFirst();
        assertEquals(new Paging.PageNumber("page", 1, Found.BY_NAME), parameterized.paging());
        String nothing = ": a reference within the document resolves to nothing";
        String pointer = ": a reference within the document is not a JSON pointer";
        for (String[] refused : new String[][]{{"/missing", "~1missing", nothing}, {"/past", "~1past", nothing},
                {"/named", "~1named", nothing},
                {"/through", "~1through", nothing}, {"/unpointed", "~1unpointed", pointer},
                {"/undecoded", "~1undecoded", pointer}, {"/odd things", "*", nothing}}) {
            ApiDocumentException e = assertThrows(ApiDocumentException.class,
                    () -> OpenApi.reader().read(document, List.of(refused[0])));
            assertEquals("openapi.reference at #/paths/" + refused[1]
                    + "/get/responses/200/content/application~1json/schema/$ref" + refused[2], e.getMessage());
            assertFalse(e.getMessage().contains("odd things"), e::getMessage);
        }
    }

    @Test
    void whatIsNotADocumentOfOpenApi() {
        assertRefused("openapi.version at #/openapi: ", () -> OpenApi.reader().resources(OpenApi.text(
                "info: {title: t, version: '1'}\npaths: {}\n")));
        assertRefused("openapi.malformed", () -> OpenApi.reader().resources(OpenApi.text("")));
        assertRefused("openapi.malformed", () -> OpenApi.reader().resources(OpenApi.text("# a comment alone\n")));
        assertFalse(OpenApi.reader().reads("{\"swagger\": \"2.0\"}".getBytes(StandardCharsets.UTF_8)));
        // a number past the parser's bound of 1,000 digits, refused at its place and for what it is
        ApiDocument digits = OpenApi.text("{\"openapi\": \"3.1.0\", \"x\": " + "1".repeat(1001) + "}");
        ApiDocumentException refused = assertThrows(ApiDocumentException.class,
                () -> OpenApi.reader().resources(digits));
        assertTrue(refused.getMessage().startsWith("openapi.malformed at line 1, column "), refused::getMessage);
        assertTrue(refused.getMessage().endsWith(": the document, or a number or a string in it, is longer than the"
                + " reader accepts"), refused::getMessage);
    }

    @Test
    void jsonAfterAByteOrderMarkAndWhiteSpaceIsReadAsJson() {
        byte[] json = ("\uFEFF \n{\"openapi\":\"3.0.3\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":"
                + "{\"/things\":{\"get\":{\"responses\":{\"200\":{\"description\":\"d\",\"content\":"
                + "{\"application/json\":{\"schema\":{\"type\":\"array\",\"items\":{\"type\":\"object\"}}}}}}}}},"
                + "\"x\":{\"a\":1,\"a\":2}}").getBytes(StandardCharsets.UTF_8);
        assertTrue(OpenApi.reader().reads(json));
        // read as JSON, not as YAML: the key twice is refused at its line in the JSON
        ApiDocumentException refused = assertThrows(ApiDocumentException.class,
                () -> OpenApi.reader().resources(new ApiDocument("bom.json", json, null)));
        assertTrue(refused.getMessage().startsWith("openapi.duplicate-key at line 2,"), refused::getMessage);
    }

    // a get's answer: a response of a status, with one media type of a schema
    private static String answer(String status, String media, String schema) {
        return "{responses: {'" + status + "': {description: d, content: {" + media + ": {schema: " + schema
                + "}}}}}";
    }

    private static String ref(String pointer) {
        return "{$ref: '" + pointer + "'}";
    }

    private static ApiOutline outline(String servers) throws ApiDocumentException {
        return OpenApi.reader().read(OpenApi.text(HEAD + servers + "paths:\n  /things: {get: "
                + answer("200", "application/json", LIST) + "}\n"), List.of("/things"));
    }

    private static void assertRefused(String start, Executable read) {
        ApiDocumentException refused = assertThrows(ApiDocumentException.class, read);
        assertTrue(refused.getMessage().startsWith(start), refused::getMessage);
    }
}
