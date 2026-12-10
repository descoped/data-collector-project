package io.descoped.dc.dsl;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.auth.AuthFeature;
import io.descoped.dc.dsl.core.FeaturePrinting;
import io.descoped.dc.dsl.core.Features;
import io.descoped.dc.dsl.core.Grammar;
import io.descoped.dc.dsl.core.Parser;
import io.descoped.dc.dsl.crawl.CrawlFeature;
import io.descoped.dc.dsl.journey.JourneyFeature;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.Language;
import io.descoped.dc.dsl.syntax.Tokens;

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

    // the names of the features that have a grammar and a printing, those a feature builds on first
    private static final List<String> FEATURES = List.of(ApiFeature.NAME, CrawlFeature.NAME, JourneyFeature.NAME,
            AuthFeature.NAME);

    /**
     * The grammars of the built-in features for a parser, each built on the grammars it builds on.
     *
     * @param parser the parser they read through
     * @return the grammars by the name of their feature
     */
    static Map<String, Grammar> grammars(Parser parser) {
        return Features.grammars(parser, FEATURES);
    }

    /**
     * The printing of the statements of the built-in features.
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
