package org.example.dc.lines.tests;

import io.descoped.dc.testkit.language.FeatureDocuments;
import org.junit.jupiter.api.Test;

/*
 * The documents of lines 1 in docs: its reference (lines.md), its JSON document for tools (lines-1.json) and its
 * TextMate grammar (lines.tmLanguage.json), each as the language's own tables write them. -Dgolden.update=true writes
 * them; a reference that does not exist yet is written with its tables in place, for the text around them.
 */
class LinesDocumentsTest {

    @Test
    void theDocumentsAreWrittenFromTheTables() {
        FeatureDocuments.of(Lines.language()).assertWritten();
    }
}
