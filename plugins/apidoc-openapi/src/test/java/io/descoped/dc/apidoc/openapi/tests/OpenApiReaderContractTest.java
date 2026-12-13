package io.descoped.dc.apidoc.openapi.tests;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.testkit.draft.ApiDocumentReaderContract;

import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The reader {@code openapi} passes the contract of a reader of API documents: it refuses, without showing them, a
 * YAML document whose aliases would make it large, a key twice in an object, a document nested too deep, a YAML
 * stream of two documents, JSON and YAML that are not well-formed, Swagger 2.0, another version of OpenAPI and a
 * document that is no object; and it reads a document whose references name a URL without fetching it.
 */
class OpenApiReaderContractTest extends ApiDocumentReaderContract {

    @Override
    protected ApiDocumentReader reader() {
        return OpenApi.reader();
    }

    @Override
    protected ApiDocument document() {
        return OpenApi.document(OpenApi.HELPDESK, null);
    }

    @Override
    protected List<byte[]> refused(String marker) {
        return List.of(
                bytes("openapi: 3.1.0\ninfo: {title: t, version: '1'}\npaths: {}\nx-a: &a [\"" + marker + "\", \""
                        + marker + "\"]\nx-b: &b [*a, *a, *a]\nx-c: [*b, *b, *b]\n"),
                bytes("{\"openapi\":\"3.1.0\",\"info\":{\"title\":\"t\",\"version\":\"1\"},\"paths\":{},"
                        + "\"paths\":{\"/" + marker + "\":{}}}"),
                bytes("openapi: 3.1.0\ninfo: {title: t, version: '1'}\npaths: {}\npaths: {/x: {summary: " + marker
                        + "}}\n"),
                bytes("{\"openapi\":\"3.1.0\",\"info\":{\"title\":\"" + marker),
                bytes("openapi: 3.1.0\ninfo: [" + marker + "\n  - :\n"),
                bytes("{\"swagger\":\"2.0\",\"info\":{\"title\":\"" + marker + "\",\"version\":\"1\"},\"paths\":{}}"),
                bytes("{\"openapi\":\"2.9.0\",\"info\":{\"title\":\"" + marker + "\",\"version\":\"1\"},"
                        + "\"paths\":{}}"),
                bytes("[\"" + marker + "\"]"),
                bytes("openapi: 3.1.0\ninfo: {title: t, version: '1'}\npaths: {}\n---\nx-" + marker + ": 1\n"),
                bytes("{\"openapi\":\"3.1.0\",\"x-deep\":" + "[".repeat(70) + "\"" + marker + "\""
                        + "]".repeat(70) + "}"));
    }

    @Override
    protected byte[] referencing(String url) {
        return bytes("{\"openapi\":\"3.1.0\",\"info\":{\"title\":\"t\",\"version\":\"1\"},"
                + "\"externalDocs\":{\"url\":\"" + url + "/docs\"},"
                + "\"paths\":{\"/things\":{\"get\":{\"responses\":{\"200\":{\"description\":\"d\",\"content\":"
                + "{\"application/json\":{\"schema\":{\"$ref\":\"" + url + "#/components/schemas/Things\"}}}}}}},"
                + "\"/others\":{\"$ref\":\"" + url + "/paths.json\"}},"
                + "\"components\":{\"schemas\":{\"Thing\":{\"$ref\":\"" + url + "/thing.json\"}}}}");
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
