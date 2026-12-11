package io.descoped.dc.dsl;

import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.TextMateGrammar;
import io.descoped.dc.dsl.language.Version;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The TextMate grammar is written from the tables of the language: every pattern in it is a regular expression, and
 * the words of the features stand in it, a statement's at the start of a line, the name of a query language before its
 * query. The patterns are compiled with {@code java.util.regex}, while editors and Shiki read them with Oniguruma: the
 * grammar uses only what both read alike (alternation, fixed-width lookbehind, {@code (?!)}), and the site's build,
 * which loads the grammar into Shiki, fails on one Shiki cannot read.
 */
class TextMateGrammarTest {

    // the built-in features and a query language, as dc has them with its query languages
    private static final String GRAMMAR = TextMateGrammar.json(Stream.concat(BuiltIn.LANGUAGE.features().stream(),
            Stream.of(Feature.queryLanguage("jq", Version.of(1), "jq query", "A query.",
                    new Feature.Queries("JSON", true, true, true), List.of()))).toList());
    private static final Pattern PATTERN = Pattern.compile("\"(?:match|begin|end)\": \"((?:[^\"\\\\]|\\\\.)*)\"");

    // the patterns as JSON writes them, unescaped
    private static List<String> patterns() {
        List<String> patterns = new ArrayList<>();
        Matcher matcher = PATTERN.matcher(GRAMMAR);
        while (matcher.find()) {
            patterns.add(matcher.group(1).replace("\\\"", "\"").replace("\\\\", "\\"));
        }
        return patterns;
    }

    @Test
    void thatEveryPatternIsARegularExpression() {
        List<String> patterns = patterns();
        assertFalse(patterns.isEmpty());
        for (String pattern : patterns) {
            assertDoesNotThrow(() -> Pattern.compile(pattern), pattern);
        }
    }

    // a word that starts a statement is a keyword at the start of a line, and the name after a word that declares a
    // function is the function's
    @Test
    void thatTheWordsOfTheFeaturesStandInIt() {
        String statement = pattern("statement");
        for (String word : List.of("specification", "topic", "source", "feed", "items", "store", "next", "crawl",
                "journey", "auth")) {
            assertTrue(Pattern.compile(statement).matcher("  " + word + " x").lookingAt(), word);
        }
        Matcher declaration = Pattern.compile(pattern("declaration")).matcher("  feed enheter \"/enheter\" {");
        assertTrue(declaration.lookingAt());
        assertEquals("enheter", declaration.group(2));
        assertFalse(Pattern.compile(statement).matcher("  feeds x").lookingAt(), "a longer name is no word");
    }

    // a query is its language's name and a raw literal, whose '' is a quote
    @Test
    void thatAQueryIsColouredAsOne() {
        String query = "items jq '._embedded.enheter[]' key";
        Matcher matcher = Pattern.compile(pattern("query")).matcher(query);
        assertTrue(matcher.find());
        assertEquals("jq", matcher.group(1));
        Matcher keyword = Pattern.compile(pattern("keyword")).matcher(query);
        assertTrue(keyword.find());
        assertEquals("key", keyword.group(), "key, which follows a query, is a keyword");
        Matcher argument = Pattern.compile(pattern("keyword")).matcher("call doc(id = page, url = next)");
        assertFalse(argument.find(), "id and url, the names of arguments, are no keywords");
    }

    // a plug-in's feature has a grammar of its own, injected into the language's: a query language's name before its
    // query, a fetcher's options, and a connector's words as dc's own are coloured
    @Test
    void thatAPlugInsFeatureHasAGrammarInjectedIntoTheLanguages() {
        String css = TextMateGrammar.injection(Feature.queryLanguage("css", Version.of(1), "CSS selector",
                "A selector.", new Feature.Queries("HTML", false, false, true), List.of()));
        assertTrue(css.contains("\"scopeName\": \"dc.injection.css\""), css);
        assertTrue(css.contains("\"injectTo\"") && css.contains("\"injectionSelector\": \"L:source.dc"), css);
        Matcher query = Pattern.compile(pattern(css, "query")).matcher("items css 'li.product'");
        assertTrue(query.find());
        assertEquals("css", query.group(1));

        String browser = TextMateGrammar.injection(Feature.fetcher("browser", Version.of(1), "Renders a page.",
                List.of(new io.descoped.dc.dsl.language.FeatureOption("wait", "string", "what to wait for", false)),
                List.of()));
        Matcher option = Pattern.compile(pattern(browser, "option")).matcher("fetch with browser(wait = 'load')");
        assertTrue(option.find());
        assertEquals("wait", option.group(1));
        assertFalse(browser.contains("\"statement\""), "a fetcher's name is no statement");

        String catalog = TextMateGrammar.injection(ConnectorGrammarTest.catalog(new Version(1, 1)));
        assertTrue(Pattern.compile(pattern(catalog, "statement")).matcher("    shelves all {").lookingAt());
        Matcher keyword = Pattern.compile(pattern(catalog, "keyword")).matcher("    files up to 10 MB");
        assertTrue(keyword.find());
        assertEquals("up", keyword.group(1));
        for (String grammar : List.of(css, browser, catalog)) {
            Matcher matcher = PATTERN.matcher(grammar);
            while (matcher.find()) {
                String pattern = matcher.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
                assertDoesNotThrow(() -> Pattern.compile(pattern), pattern);
            }
        }
    }

    // the first pattern of a rule of the repository: its match, or its begin
    private static String pattern(String rule) {
        return pattern(GRAMMAR, rule);
    }

    private static String pattern(String grammar, String rule) {
        int at = grammar.indexOf("\"" + rule + "\": {");
        assertTrue(at >= 0, rule);
        Matcher matcher = PATTERN.matcher(grammar);
        assertTrue(matcher.find(at), rule);
        return matcher.group(1).replace("\\\"", "\"").replace("\\\\", "\\");
    }
}
