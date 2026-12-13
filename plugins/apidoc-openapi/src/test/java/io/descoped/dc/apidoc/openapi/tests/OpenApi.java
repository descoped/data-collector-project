package io.descoped.dc.apidoc.openapi.tests;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.testkit.plugin.PluginCheck;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What the tests share: the reader as dc finds it, and the documents of the tests.
 */
final class OpenApi {

    static final Path DOCUMENTS = Path.of("src/test/resources/documents");
    static final Path GOLDEN = Path.of("src/test/resources/golden");

    /** A document made up in the shape of a wiki's REST API v2, OpenAPI 3.0 in JSON, with its notice beside it. */
    static final String CONFLUENCE = "confluence-shaped.json";
    /** A made-up help desk, OpenAPI 3.1 in YAML: each way of paging and each kind of security scheme. */
    static final String HELPDESK = "helpdesk.yaml";

    private OpenApi() {
    }

    static ApiDocumentReader reader() {
        return PluginCheck.provider(ApiDocumentReader.class, OpenApiPluginTest.MODULE);
    }

    static byte[] bytes(String name) {
        try {
            return Files.readAllBytes(DOCUMENTS.resolve(name));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static ApiDocument document(String name, String service) {
        return new ApiDocument(name, bytes(name), service);
    }

    static ApiDocument text(String text) {
        return new ApiDocument("test.yaml", text.getBytes(StandardCharsets.UTF_8), null);
    }
}
