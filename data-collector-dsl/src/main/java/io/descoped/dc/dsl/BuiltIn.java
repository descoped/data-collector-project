package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.connector.Connectors;
import io.descoped.dc.dsl.core.FeaturePrinting;
import io.descoped.dc.dsl.core.Features;
import io.descoped.dc.dsl.core.Grammar;
import io.descoped.dc.dsl.core.Parser;
import io.descoped.dc.dsl.crawl.CrawlFeature;
import io.descoped.dc.dsl.journey.JourneyFeature;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.syntax.Tokens;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The language the parser and the formatter read and print: the core and the built-in features, {@code api},
 * {@code crawl}, {@code journey} and {@code auth}, with the grammar and the printing of each. This is the one place
 * that names every feature; no feature names another but those it builds on.
 */
public final class BuiltIn {

    /**
     * The features the parser reads: the core, {@code api}, {@code crawl}, {@code journey} and {@code auth}.
     */
    public static final Language LANGUAGE = new Language(List.of(CoreFeature.FEATURE, ApiFeature.FEATURE,
            CrawlFeature.FEATURE, JourneyFeature.FEATURE, AuthFeature.FEATURE));

    private BuiltIn() {
    }

    // the names of the features that have a grammar and a printing, those a feature builds on first, and the one
    // grammar and printing of every connector
    private static final List<String> FEATURES = List.of(ApiFeature.NAME, CrawlFeature.NAME, JourneyFeature.NAME,
            AuthFeature.NAME, Connectors.NAME);

    /**
     * The grammars of the built-in features of the parser's language for a parser, each built on the grammars it
     * builds on, and the one grammar of every connector of the language, which reads it by its tables.
     *
     * @param parser the parser they read through
     * @return the grammars by the name of their feature
     */
    static Map<String, Grammar> grammars(Parser parser) {
        Map<String, Grammar> all = Features.grammars(parser, FEATURES);
        Grammar connectors = all.get(Connectors.NAME);
        Map<String, Grammar> grammars = new LinkedHashMap<>();
        for (Feature feature : parser.language().features()) {
            Grammar grammar = feature.kind() == Feature.Kind.CONNECTOR ? connectors
                    : all.get(feature.name());
            if (grammar != null) {
                grammars.put(feature.name(), grammar);
            }
        }
        return grammars;
    }

    /**
     * Checks that the parser can read a language: it has the core, and each of its domains is one of the built-in
     * features, since the parser has a grammar for those alone. A domain is read by the grammar of the built-in domain
     * of its name, so its tables are that domain's, in a version of its own. A connector is read by its tables, and
     * the other features by their kind.
     *
     * @param language the language
     * @return the language
     * @throws NullPointerException     if the language is {@code null}
     * @throws IllegalArgumentException if the parser cannot read it
     */
    static Language readable(Language language) {
        Objects.requireNonNull(language, "language");
        if (!language.features().contains(CoreFeature.FEATURE)) {
            throw new IllegalArgumentException("the language lacks the core, which every specification uses");
        }
        for (Feature feature : language.features()) {
            if (feature.kind() == Feature.Kind.DOMAIN && LANGUAGE.feature(feature.name()) == null) {
                throw new IllegalArgumentException("the parser has no grammar of the domain " + feature.name()
                        + ": a language has the built-in domains, and features of the other kinds");
            }
        }
        return language;
    }

    /**
     * The printing of the statements of the built-in features, and of every connector.
     *
     * @return the printings
     */
    static List<FeaturePrinting> printings() {
        return Features.printings(FEATURES);
    }

    /**
     * Whether a text is a name that a query reads alone, as the value of that name: a name that is not {@code body},
     * {@code json-items} or {@code xml-items}, which are terms of their own, and not a word that starts a statement,
     * which a query never takes, so that a query that is missing does not take the word of the next statement.
     *
     * @param text the text
     * @return {@code true} when a query reads the text alone as a name
     * @throws NullPointerException if the text is {@code null}
     */
    public static boolean isNameTerm(String text) {
        return Tokens.isName(Objects.requireNonNull(text, "text")) && LANGUAGE.isNameTerm(text);
    }
}
