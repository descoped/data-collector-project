package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureDocument;
import io.descoped.dc.dsl.language.FeatureTables;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.SpecCodes;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.language.WordBuilder;
import io.descoped.dc.dsl.syntax.SyntaxDiagnostic;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The versions of a feature and of its words: each word has the minor of its feature it came in, a text that names an
 * earlier minor does not use it ({@code spec.later-word}), and a domain named in a version its language does not read
 * is refused at the uses line ({@code spec.unknown-version}). The language here has {@code api 1.2}, whose word
 * {@code process} came in {@code 1.2}: the tables of api 1 in another version, made up for the test.
 */
class VersionsTest {

    private static final Language API_1_2 = new Language(List.of(CoreFeature.FEATURE, apiWithLaterProcess()));

    private static Feature apiWithLaterProcess() {
        Feature api = ApiFeature.FEATURE;
        List<Word> words = api.words().stream().map(word -> !word.word().equals("process") ? word
                : new Word(word.word(), word.in(), word.group(), word.order(), word.follows(), word.required(),
                word.repeats(), word.excludes(), word.byDefault(), word.meaning(), word.codes(), 2)).toList();
        return new Feature(api.name(), new Version(1, 2), api.kind(), api.title(), api.meaning(), api.buildsOn(),
                api.queries(), api.blocks(), api.slots(), words, api.takes(), api.reserved(), api.functions(),
                api.signers(), api.options(), api.codes());
    }

    private static String text(String uses) {
        return """
                specification S "s" {
                  uses %s
                  topic "t"
                  get f "/f" {
                    process "p"
                  }
                }
                """.formatted(uses);
    }

    private static List<String> codes(String text) {
        return SpecificationParser.parse("t.dc", text, API_1_2).diagnostics().stream().map(SyntaxDiagnostic::code)
                .toList();
    }

    @Test
    void aWordOfALaterMinorThanTheUsesLineNamesIsRefusedAtTheWord() {
        assertEquals(List.of(), codes(text("api 1.2")));
        List<SyntaxDiagnostic> earlier = SpecificationParser.parse("t.dc", text("api 1.1"), API_1_2).diagnostics();
        assertEquals(List.of(SpecCodes.LATER_WORD), earlier.stream().map(SyntaxDiagnostic::code).toList());
        assertEquals(5, earlier.getFirst().span().line(), "at the word");
        assertEquals("'process' is a keyword of api 1.2, and the uses line names api 1.1: name the version the "
                + "specification is written for, such as uses api 1.2", earlier.getFirst().message());
        assertEquals(List.of(SpecCodes.LATER_WORD), codes(text("api 1")));
        // a text without the word is written for every minor that reads it
        assertEquals(List.of(), codes(text("api 1").replace("    process \"p\"\n", "")));
    }

    @Test
    void aDomainInAVersionItsLanguageDoesNotReadIsRefusedAtTheUsesLine() {
        List<SyntaxDiagnostic> later = SpecificationParser.parse("t.dc", text("api 1.3"), API_1_2).diagnostics();
        assertEquals(List.of(SpecCodes.UNKNOWN_VERSION), later.stream().map(SyntaxDiagnostic::code).toList());
        assertEquals(2, later.getFirst().span().line());
        assertEquals(8, later.getFirst().span().column(), "at the feature's entry on the line");
        assertEquals("the language has api 1.2, which does not parse api 1.3: a version parses a specification "
                + "of its major, written for its minor or an earlier one", later.getFirst().message());
        // another major: the words are read, and no word of it is later than the version the line names
        assertEquals(List.of(SpecCodes.UNKNOWN_VERSION), codes(text("api 2")));
        // a feature of another kind is the check's to compare: the parser reads it by its kind
        assertEquals(List.of(), SpecificationParser.parse("t.dc", text("api 1, jq 7").replace("    process \"p\"\n",
                ""), BuiltIn.LANGUAGE).diagnostics());
    }

    @Test
    void theBuiltInFeaturesAreAtTheirFirstVersionAndEveryWordCameInIt() {
        List<SyntaxDiagnostic> later = SpecificationParser.parse("t.dc", text("api 1.1")).diagnostics();
        assertEquals(List.of(SpecCodes.UNKNOWN_VERSION), later.stream().map(SyntaxDiagnostic::code).toList());
        for (Feature feature : BuiltIn.LANGUAGE.features()) {
            assertEquals(0, feature.version().minor(), feature.name());
            for (Word word : feature.words()) {
                assertEquals(0, word.since(), word.word());
            }
        }
    }

    @Test
    void theDocumentsOfAWordSayTheMinorItCameIn() {
        Feature api = apiWithLaterProcess();
        String json = FeatureDocument.json(api);
        assertTrue(json.contains("\"since\": 2"), "process came in 1.2");
        assertFalse(FeatureDocument.json(ApiFeature.FEATURE).contains("\"since\""));
        assertTrue(FeatureTables.section("words", api, API_1_2).contains("since `api 1.2`"));
        WordBuilder word = WordBuilder.word("w", "b", "g", 0).means("A word.").since(-1);
        assertThrows(IllegalArgumentException.class, word::build);
    }
}
