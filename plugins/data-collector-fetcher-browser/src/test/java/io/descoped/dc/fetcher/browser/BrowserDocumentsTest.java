package io.descoped.dc.fetcher.browser;

import io.descoped.dc.testkit.language.FeatureDocuments;
import org.junit.jupiter.api.Test;

/**
 * The documents of {@code browser 1} in {@code docs} of this module: its JSON document, its reference and its
 * TextMate grammar, each written from the fetcher's own tables. {@code -Dgolden.update=true} writes them.
 */
class BrowserDocumentsTest {

    @Test
    void theDocumentsAreWrittenFromTheTables() {
        FeatureDocuments.of(new BrowserFetcherProvider()).assertWritten();
    }
}
