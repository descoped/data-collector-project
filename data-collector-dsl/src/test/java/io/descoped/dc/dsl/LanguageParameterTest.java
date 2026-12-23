package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.NameTerm;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureFunction;
import io.descoped.dc.dsl.language.FeatureOption;
import io.descoped.dc.dsl.language.FeatureSigner;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Version;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The language is a parameter of the parser and the formatter: an application gives the language of every feature it
 * has, the built-in ones and those of its query languages, function providers and of signers, and fetchers. A
 * text reads the same in such a language as in the built-in one, and the language refuses a feature whose name or word
 * another feature has.
 */
class LanguageParameterTest {

    private static final Version ONE = Version.of(1);

    /** The built-in features and a feature of every other kind, as an application such as dc's server has them. */
    static final Language WITH_PLUG_INS = new Language(withPlugIns());

    private static List<Feature> withPlugIns() {
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        for (String name : List.of("jq", "xpath", "regex", "css")) {
            features.add(Feature.queryLanguage(name, ONE, name + " query", "A query.", new Feature.Queries("A value.",
                    false, "jq".equals(name), true), List.of()));
        }
        features.add(Feature.functions("sign", ONE, "Functions.", List.of(new FeatureFunction("f", "A function.",
                List.of(), "text")), List.of()));
        features.add(Feature.signers("hmac", ONE, "Signers.", List.of(new FeatureSigner("request", "A signer.",
                List.of(), List.of("Signature"))), List.of()));
        features.add(Feature.fetcher("browser", ONE, "A fetcher.", List.of(new FeatureOption("wait", "text",
                "An option.", false)), List.of()));
        return features;
    }

    @TestFactory
    Stream<DynamicTest> everyExampleReadsToTheSameTreeInALanguageWithPlugIns() {
        return Texts.documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document), () -> {
            String text = Texts.read(document);
            ParseResult builtIn = SpecificationParser.parse(name(document), text);
            ParseResult withPlugIns = SpecificationParser.parse(name(document), text, WITH_PLUG_INS);
            assertEquals(List.of(), withPlugIns.diagnostics());
            assertEquals(builtIn.tree(), withPlugIns.tree());
            assertEquals(SpecificationFormatter.format(name(document), text).text(),
                    SpecificationFormatter.format(name(document), text, WITH_PLUG_INS).text());
        }));
    }

    private static String name(Path document) {
        return document.getFileName().toString();
    }

    // the name of a query language alone in a query is a name, as it is in the built-in language, and a query in a
    // language is a term of that language, never a term of api's
    @Test
    void theNameOfAQueryLanguageAloneIsANameAndItsQueryATermOfItsOwn() {
        String text = """
                specification S "s" {
                  uses api 1, jq 1
                  topic "t"
                  feed f "/f" {
                    start css = 1
                    items jq '.a' key jq '.id' {
                      store jq
                    }
                    next css = css + 1
                  }
                }
                """;
        ParseResult builtIn = SpecificationParser.parse("t.dc", text);
        ParseResult withPlugIns = SpecificationParser.parse("t.dc", text, WITH_PLUG_INS);
        assertEquals(List.of(), withPlugIns.diagnostics());
        assertEquals(builtIn.tree(), withPlugIns.tree());
        assertTrue(WITH_PLUG_INS.isNameTerm("css"), "a query language's name is a name of a query");
        assertFalse(WITH_PLUG_INS.isNameTerm("body"), "body is api's term");
        io.descoped.dc.dsl.api.Feed feed = (io.descoped.dc.dsl.api.Feed) withPlugIns.tree().specification()
                .functions().getFirst();
        io.descoped.dc.dsl.api.Next next = (io.descoped.dc.dsl.api.Next) feed.paging().get(1);
        assertEquals("css", assertInstanceOf(NameTerm.class, next.query().terms().getFirst()).name().text());
    }

    @Test
    void theLanguageRefusesAFeatureNamedAsAWordOfAnother() {
        for (String word : List.of("items", "topic", "within", "follow")) {
            List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
            features.add(Feature.fetcher(word, ONE, "A fetcher.", List.of(), List.of()));
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> new Language(features), word);
            assertTrue(refused.getMessage().contains("is a keyword of"), refused.getMessage());
        }
        // a domain named as a word of another: the name of a feature is its own
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        features.add(new Feature("items", ONE, Feature.Kind.DOMAIN, "Items", "A domain.", List.of(), null, List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()));
        IllegalArgumentException named = assertThrows(IllegalArgumentException.class, () -> new Language(features));
        assertEquals("the name of the feature items is a keyword of api", named.getMessage());
    }

    @Test
    void aNameIsTakenWhenItIsAWordAReservedWordOrTheNameOfAFeature() {
        Language language = BuiltIn.LANGUAGE;
        for (String taken : List.of("items", "topic", "if", "api", "crawl", "core")) {
            assertTrue(language.taken(taken), taken);
        }
        for (String free : List.of("jq", "sign", "browser", "sharepoint")) {
            assertFalse(language.taken(free), free);
        }
        assertTrue(WITH_PLUG_INS.taken("browser"), "the name of a fetcher of the language");
    }

    @Test
    void theParserReadsALanguageWithTheCoreAndTheBuiltInDomainsAlone() {
        Language noCore = new Language(List.of(Feature.fetcher("browser", ONE, "A fetcher.", List.of(), List.of())));
        assertThrows(IllegalArgumentException.class, () -> SpecificationParser.parse("t.dc", "", noCore));
        Language otherDomain = new Language(List.of(CoreFeature.FEATURE, new Feature("other", ONE,
                Feature.Kind.DOMAIN, "Other", "A domain.", List.of(), null, List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), List.of(), List.of())));
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> SpecificationParser.parse("t.dc", "", otherDomain));
        assertTrue(refused.getMessage().contains("no grammar of the domain other"), refused.getMessage());
        // the core alone reads the core's words, and a word of api is no word of it
        ParseResult coreAlone = SpecificationParser.parse("t.dc", """
                specification S "s" {
                  uses api 1
                  topic "t"
                  get f "/f" {}
                }
                """, new Language(List.of(CoreFeature.FEATURE)));
        assertEquals(List.of("syntax.expected"), coreAlone.diagnostics().stream()
                .map(io.descoped.dc.dsl.syntax.SyntaxDiagnostic::code).toList());
    }
}
