package io.descoped.dc.dsl;

import io.descoped.dc.dsl.language.ApiFeature;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureFunction;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.SpecCodes;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;
import io.descoped.dc.dsl.SyntaxDiagnostic;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The tables of the language: no feature takes a word of the core or of another feature, every word stands in a
 * block a feature defines and says what it means, and the parser reads each block by its table.
 */
class LanguageTest {

    private static final Version ONE = Version.of(1);

    private static Feature language(String name) {
        return Feature.queryLanguage(name, ONE, name + " query", "A query.", new Feature.Queries("A value.", false,
                false, true), List.of());
    }

    private static Feature functions(String name) {
        return Feature.functions(name, ONE, "Functions.", List.of(new FeatureFunction("f", "A function.", List.of(),
                "text")), List.of());
    }

    @Test
    void theCoreApiAndTheQueryLanguagesOfDcTakeNoWordTwice() {
        List<Feature> features = new ArrayList<>(Language.BUILT_IN.features());
        features.add(language("jq"));
        features.add(language("xpath"));
        features.add(language("regex"));
        features.add(language("css"));
        features.add(functions("sign"));
        Language language = new Language(features);
        Map<String, String> owners = new HashMap<>();
        for (Feature feature : language.features()) {
            for (Word word : feature.words()) {
                String owner = owners.putIfAbsent(word.word(), feature.name());
                assertTrue(owner == null || owner.equals(feature.name()), word.word() + " is a word of " + owner
                        + " and of " + feature.name());
            }
        }
        assertEquals(CoreFeature.NAME, language.ownerOf("topic").name());
        assertEquals(ApiFeature.NAME, language.ownerOf("items").name());
        assertEquals("jq", language.ownerOf("jq").name());
    }

    @Test
    void aFeatureThatTakesAWordOfTheCoreOrOfAnotherFeatureIsRefused() {
        List<Feature> builtIn = Language.BUILT_IN.features();
        for (String taken : List.of("topic", "uses", "parameter", "items", "get", "body", "next")) {
            List<Feature> features = new ArrayList<>(builtIn);
            features.add(language(taken));
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> new Language(features), taken);
            assertTrue(refused.getMessage().contains("is a word of"), refused.getMessage());
        }
        List<Feature> twice = new ArrayList<>(builtIn);
        twice.add(language("jq"));
        twice.add(functions("jq"));
        assertThrows(IllegalArgumentException.class, () -> new Language(twice));
        for (String later : Language.BUILT_IN.reserved()) {
            List<Feature> features = new ArrayList<>(builtIn);
            features.add(language(later));
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> new Language(features), later);
            assertTrue(refused.getMessage().contains("kept for later"), refused.getMessage());
        }
    }

    @Test
    void everyWordStandsInABlockAndSaysWhatItMeans() {
        for (Feature feature : Language.BUILT_IN.features()) {
            assertNotNull(feature.meaning(), feature.name());
            for (Word word : feature.words()) {
                assertFalse(word.meaning() == null || word.meaning().isBlank(), word.word() + " says what it means");
                Block block = Language.BUILT_IN.block(word.in());
                if (block != null) {
                    assertTrue(word.order() < Math.max(1, block.sections().size()), word.word() + " in "
                            + block.name() + " stands in a section of its block");
                    for (String excluded : word.excludes()) {
                        assertNotNull(Language.BUILT_IN.word(word.in(), excluded), word.word() + " excludes "
                                + excluded + ", a word of " + word.in());
                    }
                }
            }
            for (Block block : feature.blocks()) {
                if (block.atLeastOne() != null) {
                    assertFalse(Language.BUILT_IN.group(block.name(), block.atLeastOne()).isEmpty(), block.name()
                            + " must have a " + block.atLeastOne() + ", a group of its words");
                }
            }
        }
    }

    @Test
    void everyCodeOfAFeatureHasAMeaningAndTheConformanceCodesAreTheCores() {
        for (Feature feature : Language.BUILT_IN.features()) {
            for (DiagnosticCode code : feature.codes()) {
                assertFalse(code.meaning().isBlank(), code.code());
            }
        }
        List<String> core = CoreFeature.FEATURE.codes().stream().map(DiagnosticCode::code).toList();
        assertTrue(core.containsAll(SpecCodes.ALL), "the core lists every code of conformance");
        assertTrue(core.containsAll(SyntaxCodes.ALL), "the core lists every code of the syntax");
    }

    @Test
    void theParserReadsEachBlockByItsTable() {
        // a required word missing, a word that stands once written twice, two words that exclude each other, and a
        // word out of the order of its block's sections
        String text = """
                specification S "s" {
                  uses api 1, jq 1
                  topic "t"
                  topic "u"
                  source "https://example.org" {
                    certificate "bundle"
                    header a = "b"
                  }
                  identity id jwt {
                    bundle "b"
                  }
                  post f "/f" {
                    body text "x"
                    part a = "y"
                    store f
                  }
                }
                """;
        List<String> codes = SpecificationParser.parse("table.dc", text).diagnostics().stream()
                .map(SyntaxDiagnostic::code).toList();
        assertEquals(List.of(SyntaxCodes.REPEATED, SyntaxCodes.OUT_OF_ORDER, SyntaxCodes.MISSING,
                SyntaxCodes.EXCLUDED), codes);
    }
}
