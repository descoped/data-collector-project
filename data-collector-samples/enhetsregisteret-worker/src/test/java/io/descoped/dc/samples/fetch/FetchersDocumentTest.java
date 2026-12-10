package io.descoped.dc.samples.fetch;

import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.test.fetch.FilesFetcher;
import io.descoped.dc.testkit.language.FeatureDocuments;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A fetcher is a feature of the language with a document of its own, as dc's features have: the test fetcher
 * {@link FilesFetcher}, registered in this module's test resources as a deployment registers its own, gives
 * {@code files-1.json}, in the form of {@code docs/language/feature.schema.json}, with its options, and the server
 * answers it at {@code GET /language/files/1}. {@code -Dgolden.update=true} writes the file.
 */
class FetchersDocumentTest {

    @Test
    void theFetcherOfTheSamplesHasItsDocument() {
        Feature files = LanguageFeatures.installed().find(FilesFetcher.NAME).orElseThrow();
        assertEquals(Feature.Kind.FETCHER, files.kind());
        assertEquals("files-1.json", FeatureDocument.fileName(files));
        FeatureDocuments.assertDocument(FeatureDocument.json(files),
                Path.of("src/test/resources/language/files-1.json"));
    }
}
