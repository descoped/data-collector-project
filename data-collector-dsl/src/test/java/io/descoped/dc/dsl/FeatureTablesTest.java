package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.journey.JourneyFeature;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureOption;
import io.descoped.dc.dsl.language.FeatureTables;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Version;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The tables of one feature in its Markdown document, as a plug-in keeps the document of its own feature: a new
 * document holds each table the feature has, a document's tables are written anew and the text around them kept, and
 * a document that misses a table, or holds one the feature has nothing for, is refused.
 */
class FeatureTablesTest {

    private static final Feature CATALOG = ConnectorGrammarTest.catalog(new Version(1, 1));
    private static final Language LANGUAGE = ConnectorGrammarTest.with(CATALOG);

    @Test
    void aFeatureHasTheTablesOfWhatItHas() {
        assertEquals(List.of("about", "blocks", "words", "takes", "codes"), FeatureTables.sections(CATALOG));
        Feature css = Feature.queryLanguage("css", Version.of(1), "CSS selector", "A selector.",
                new Feature.Queries("HTML", false, false, true), List.of());
        assertEquals(List.of("about", "words", "queries", "codes"), FeatureTables.sections(css));
        Feature browser = Feature.fetcher("browser", Version.of(1), "Renders a page.",
                List.of(new FeatureOption("wait", "text", "When the page is taken.", false)), List.of());
        assertEquals(List.of("about", "words", "options", "codes"), FeatureTables.sections(browser));
        assertEquals("""
                | Option | Type | Required | Description |
                |---|---|---|---|
                | `wait` | text | no | When the page is taken. |
                """, FeatureTables.section("options", browser, LANGUAGE));
    }

    @Test
    void aNewDocumentHoldsEveryTableAndFillsAsItIs() {
        String skeleton = FeatureTables.skeleton(CATALOG, LANGUAGE);
        assertTrue(skeleton.startsWith("---\ntitle: \"catalog 1.1\"\ndescription: >-\n  "), skeleton);
        assertTrue(skeleton.contains("\n---\n\n# catalog 1.1: The catalog\n"), skeleton);
        for (String section : FeatureTables.sections(CATALOG)) {
            assertTrue(skeleton.contains(FeatureTables.start(section) + "\n"), section);
            assertTrue(skeleton.contains(FeatureTables.end(section) + "\n"), section);
        }
        assertEquals(skeleton, FeatureTables.fill(skeleton, CATALOG, LANGUAGE));
    }

    @Test
    void theTablesAreWrittenAnewAndTheTextAroundKept() {
        String stale = FeatureTables.skeleton(CATALOG, LANGUAGE).replace("| Version | 1.1 |", "| Version | 0 |")
                + "\nWhat the author wrote.\n";
        assertTrue(stale.contains("| Version | 0 |"), stale);
        String filled = FeatureTables.fill(stale, CATALOG, LANGUAGE);
        assertTrue(filled.endsWith("\nWhat the author wrote.\n"), filled);
        assertEquals(FeatureTables.skeleton(CATALOG, LANGUAGE) + "\nWhat the author wrote.\n", filled);
    }

    // the tables of the built-in words are held to what the grammar reads: one status or more, and a next that may
    // add or take a number
    @Test
    void theRestartAndNextRowsGiveTheSyntaxTheGrammarReads() {
        String restart = "`\"restart\" \"when\" \"status\" number { \",\" number }`";
        String next = "`\"next\" name \"=\" query [ ( \"+\" \\| \"-\" ) number ]`";
        String api = FeatureTables.section("words", ApiFeature.FEATURE, BuiltIn.LANGUAGE);
        assertTrue(api.contains(restart), api);
        String journey = FeatureTables.section("takes", JourneyFeature.FEATURE, BuiltIn.LANGUAGE);
        assertTrue(journey.contains(restart), journey);
        assertTrue(journey.contains(next), journey);
        String auth = FeatureTables.section("takes", AuthFeature.FEATURE, BuiltIn.LANGUAGE);
        assertTrue(auth.contains(next), auth);
    }

    @Test
    void aMissingOrAnExtraTableIsRefused() {
        String skeleton = FeatureTables.skeleton(CATALOG, LANGUAGE);
        String missing = skeleton.replace(FeatureTables.start("codes"), "");
        assertTrue(assertThrows(IllegalArgumentException.class, () -> FeatureTables.fill(missing, CATALOG, LANGUAGE))
                .getMessage().contains("no table codes"));
        String extra = skeleton + FeatureTables.start("queries") + "\n" + FeatureTables.end("queries") + "\n";
        assertTrue(assertThrows(IllegalArgumentException.class, () -> FeatureTables.fill(extra, CATALOG, LANGUAGE))
                .getMessage().contains("a table queries"));
    }
}
