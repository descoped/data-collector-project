package io.descoped.dc.query.css.tests;

import io.descoped.dc.testkit.language.FeatureDocuments;
import org.junit.jupiter.api.Test;

/**
 * The documents of {@code css 1} in {@code docs} of this module: its JSON document, its reference and its TextMate
 * grammar, each written from the language's own tables. {@code -Dgolden.update=true} writes them.
 */
class CssDocumentsTest {

    @Test
    void theDocumentsAreWrittenFromTheTables() {
        FeatureDocuments.of(Css.language()).assertWritten();
    }
}
