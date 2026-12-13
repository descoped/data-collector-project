package io.descoped.dc.apidoc.odata.tests;

import io.descoped.dc.api.draft.ApiDocument;
import io.descoped.dc.api.draft.ApiDocumentReader;
import io.descoped.dc.testkit.plugin.PluginCheck;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * What the tests share: the reader as dc finds it, and the documents of the tests.
 */
final class OData {

    static final Path DOCUMENTS = Path.of("src/test/resources/documents");
    static final Path GOLDEN = Path.of("src/test/resources/golden");

    /** A cut of Microsoft Graph's v1.0 metadata, as published, with its notice beside it. */
    static final String GRAPH = "graph-v1.0-cut.xml";
    /** A CSDL 4.01 document written for the tests: a made-up shop. */
    static final String ANNOTATED = "annotated.xml";

    private OData() {
    }

    static ApiDocumentReader reader() {
        return PluginCheck.provider(ApiDocumentReader.class, ODataPluginTest.MODULE);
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
}
