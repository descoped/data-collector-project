package io.descoped.dc.samples.signing;

import io.descoped.dc.core.language.LanguageFeatures;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.test.language.LanguageDocuments;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A provider of signers is a feature of the language with a document of its own, as dc's features have: the sample
 * provider {@link TestSigners}, registered in this module's test resources as a deployment registers its own, gives
 * {@code hmac-1.json}, in the form of {@code docs/language/feature.schema.json}, and the server answers it at
 * {@code GET /language/hmac/1}. {@code -Dgolden.update=true} writes the file.
 */
class SignersDocumentTest {

    @Test
    void theProviderOfTheSamplesHasItsDocument() {
        Feature hmac = LanguageFeatures.installed().find("hmac").orElseThrow();
        assertEquals(Feature.Kind.SIGNERS, hmac.kind());
        assertEquals("hmac-1.json", FeatureDocument.fileName(hmac));
        LanguageDocuments.assertDocument(FeatureDocument.json(hmac),
                Path.of("src/test/resources/language/hmac-1.json"));
    }
}
