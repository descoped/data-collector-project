package io.descoped.dc.dsl.model;

import io.descoped.dc.dsl.BuiltIn;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.FeatureFunction;
import io.descoped.dc.dsl.language.FeatureOption;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.language.Version;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.TestFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The language is a parameter of the reader and the printer: every example reads to the same model, and prints to the
 * same text, in the built-in language and in one that has a feature of every other kind besides, as dc's server has.
 */
class LanguageParameterTest {

    private static final Version ONE = Version.of(1);

    private static Language withPlugIns() {
        List<Feature> features = new ArrayList<>(BuiltIn.LANGUAGE.features());
        for (String name : List.of("jq", "xpath", "regex", "css")) {
            features.add(Feature.queryLanguage(name, ONE, name + " query", "A query.", new Feature.Queries("A value.",
                    false, false, true), List.of()));
        }
        features.add(Feature.functions("sign", ONE, "Functions.", List.of(new FeatureFunction("f", "A function.",
                List.of(), "text")), List.of()));
        features.add(Feature.fetcher("browser", ONE, "A fetcher.", List.of(new FeatureOption("wait", "text",
                "An option.", false)), List.of()));
        return new Language(features);
    }

    @TestFactory
    Stream<DynamicTest> everyExampleReadsAndPrintsTheSameInALanguageWithPlugIns() {
        Language language = withPlugIns();
        return Texts.documents().stream().map(document -> DynamicTest.dynamicTest(Texts.name(document), () -> {
            String text = Texts.read(document);
            ReadResult builtIn = SpecificationReader.read("t.dc", text);
            ReadResult withPlugIns = SpecificationReader.read("t.dc", text, language);
            assertEquals(List.of(), withPlugIns.diagnostics());
            assertEquals(builtIn.specification(), withPlugIns.specification());
            assertEquals(SpecificationPrinter.print(builtIn.specification()),
                    SpecificationPrinter.print(withPlugIns.specification(), language));
        }));
    }
}
