package io.descoped.dc.samples.functions;

import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.testkit.language.FeatureDocuments;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A provider of functions is a feature of the language with a document of its own, as dc's features have: the sample
 * provider {@link TestFunctions}, registered in this module's test resources as a deployment registers its own, gives
 * {@code sign-1.json}, in the form of {@code docs/language/feature.schema.json}, and the server answers it at
 * {@code GET /language/sign/1}. {@code -Dgolden.update=true} writes the file.
 */
class FunctionsDocumentTest {

    @Test
    void theProviderOfTheSamplesHasItsDocument() {
        Feature sign = LanguageFeatures.installed().find("sign").orElseThrow();
        assertEquals("sign-1.json", FeatureDocument.fileName(sign));
        FeatureDocuments.assertDocument(FeatureDocument.json(sign), Path.of("src/test/resources/language/sign-1.json"));
    }
}
