package io.descoped.dc.samples.connector;

import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.test.connector.CatalogConnector;
import io.descoped.dc.testkit.language.FeatureDocuments;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A connector is a feature of the language with a document of its own, as dc's features have: the test connector
 * {@link CatalogConnector}, registered in this module's test resources as a deployment registers its own, gives
 * {@code catalog-1.json}, in the form of {@code docs/language/feature.schema.json}, with its blocks, its words (its
 * function word first, which dc makes), the login line it takes from {@code auth} and its codes, and the server
 * answers it at {@code GET /language/catalog/1}. {@code -Dgolden.update=true} writes the file.
 */
class ConnectorsDocumentTest {

    @Test
    void theConnectorOfTheSamplesHasItsDocument() {
        Feature catalog = LanguageFeatures.installed().find(CatalogConnector.NAME).orElseThrow();
        assertEquals(Feature.Kind.CONNECTOR, catalog.kind());
        assertEquals(List.of("api", "auth"), catalog.buildsOn());
        assertEquals("catalog-1.json", FeatureDocument.fileName(catalog));
        FeatureDocuments.assertDocument(FeatureDocument.json(catalog),
                Path.of("src/test/resources/language/catalog-1.json"));
    }
}
