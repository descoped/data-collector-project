package io.descoped.dc.core.query;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.compile.CompiledModel;
import java.util.Map;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The query languages are found by their names among the providers: core's jq, xpath and regex, and css from
 * data-collector-query-css, which the tests have. A name two providers give, one that is not a name of the text, or
 * one the language takes (a word, such as a term of a query, a word kept for later, core or api) is refused; a query
 * whose language no provider has is an error at its place.
 */
class QueryLanguagesTest {

    // a language that is only a name; without one, it fails to give it, as a provider with a defect would
    record Named(String name) implements QueryLanguage {

        @Override
        public String name() {
            if (name == null) {
                throw new UnsupportedOperationException("secret");
            }
            return name;
        }

        @Override
        public String title() {
            return name + " query";
        }

        @Override
        public FeatureVersion version() {
            return FeatureVersion.of(1);
        }

        @Override
        public String meaning() {
            return "A language of the tests.";
        }

        @Override
        public String gives() {
            return "Nothing a run reads.";
        }

        @Override
        public boolean readsInput() {
            return false;
        }

        @Override
        public boolean takesBindings() {
            return false;
        }

        @Override
        public boolean splits() {
            return false;
        }

        @Override
        public CompiledQuery compile(String text) {
            return (document, bindings) -> null;
        }

        @Override
        public boolean isItem(Object document) {
            return false;
        }

        @Override
        public Object parse(byte[] bytes) {
            return bytes;
        }

        @Override
        public byte[] serialize(Object item) {
            return (byte[]) item;
        }

        @Override
        public String contentType() {
            return "application/octet-stream";
        }
    }

    @Test
    void thatTheInstalledLanguagesAreFoundByName() {
        QueryLanguages languages = QueryLanguages.installed();
        assertEquals(Set.of("css", "jq", "regex", "xpath"), languages.names());
        assertSame(JqLanguage.class, languages.find("jq").getClass());
        assertNull(languages.find("jsonpath"));
        assertNull(languages.find(JqLanguage.class.getName()), "a class name is no language");
    }

    @Test
    void thatANameTwoProvidersGiveIsRefused() {
        List<QueryLanguage> twice = List.of(new Named("html"), new Named("html"));
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> QueryLanguages.of(twice));
        assertTrue(failure.getMessage().startsWith("Two query languages are named html: "), failure.getMessage());
    }

    @Test
    void thatANameTheTextCannotWriteIsRefused() {
        for (String name : List.of("", "1st", "a b", "a.b")) {
            List<QueryLanguage> named = List.of(new Named(name));
            IllegalStateException failure = assertThrows(IllegalStateException.class, () -> QueryLanguages.of(named),
                    name);
            assertTrue(failure.getMessage().contains(": " + name + " ("), failure.getMessage());
        }
        assertEquals(Set.of("html-5", "_x"), QueryLanguages.of(List.of(new Named("html-5"), new Named("_x"))).names());
    }

    // a provider that fails to give its name is reported as one that gives a wrong name, not with its message
    @Test
    void thatANameThatFailsIsRefused() {
        List<QueryLanguage> unnamed = List.of(new Named(null));
        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> QueryLanguages.of(unnamed));
        assertTrue(failure.getMessage().startsWith("A query language's name cannot be read: "), failure.getMessage());
        assertTrue(failure.getMessage().endsWith(" failed with java.lang.UnsupportedOperationException"),
                failure.getMessage());
        assertFalse(failure.getMessage().contains("secret"));
    }

    // a split must give a list: a query that returns one value, the body and a whole number are refused before a run,
    // at the step's field split, and a split that does not compile is reported once, as a syntax error
    @Test
    void thatASplitThatSplitsNothingIsAnErrorAtTheStep() {
        List<Diagnostic> diagnostics = CompiledModel.compile(TextModels.read("""
                specification QUERIES "queries" {
                  uses api 1, jq 1, regex 1, css 1
                  topic "queries"

                  get start "https://api.example.test/items" {
                    items css 'li::attr(id)' key css 'li::attr(id)' {
                      store entry
                    }
                    each jq '.a' | regex '[0-9]+' {
                    }
                    each body {
                    }
                    each 7 {
                    }
                    each css 'li[' {
                    }
                    each css 'p:contains()' {
                    }
                    each css 'p:matches([)' {
                    }
                  }
                }
                """)).diagnostics();

        assertEquals(List.of(
                        "query.not-a-split start#0 split",
                        "query.not-a-split start#1 split",
                        "query.not-a-split start#2 split",
                        "query.not-a-split start#3 split",
                        "query.syntax start#4:split text",
                        "query.syntax start#5:split text",
                        "query.syntax start#6:split text"),
                diagnostics.stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " "
                        + diagnostic.field()).toList(), diagnostics::toString);
        String why = " and splits nothing: the split of items or each is a query that returns a list, such as"
                + " jq '.items[]', xpath '/feed/entry' or css 'li'";
        assertEquals("The CSS query \"li::attr(id)\" returns one value" + why, diagnostics.get(0).message());
        assertEquals("The regular expression \"[0-9]+\" returns one value" + why, diagnostics.get(1).message());
        assertEquals("The response body is one value" + why, diagnostics.get(2).message());
        assertEquals("A whole number or a boolean is one value" + why, diagnostics.get(3).message());
    }

    @Test
    void thatANameTheLanguageTakesIsRefused() {
        for (String name : List.of("items", "topic", "uses", "get", "api", "core", "fetch", "body", "json-items",
                "xml-items")) {
            List<QueryLanguage> named = List.of(new Named(name));
            IllegalStateException failure = assertThrows(IllegalStateException.class, () -> QueryLanguages.of(named),
                    name);
            assertTrue(failure.getMessage().contains("is a keyword of the language"), failure.getMessage());
        }
    }

    // a language the uses line names and no provider has is refused with the features dc has; the query's text is
    // not shown
    @Test
    void thatAQueryWhoseLanguageNoProviderHasIsAnErrorAtTheUsesLine() {
        List<Diagnostic> diagnostics = CompiledModel.compile(TextModels.read("""
                specification QUERIES "queries" {
                  uses api 1, jq 1, jsonpath 1
                  topic "queries"

                  get start "https://api.example.test/items" {
                    items jq '.items[]' key jsonpath '$.secret' {
                      store entry
                    }
                  }
                }
                """)).diagnostics();

        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals("spec.unknown-feature", diagnostic.code());
        assertNull(diagnostic.address());
        assertEquals("uses[jsonpath]", diagnostic.field());
        assertEquals("The feature jsonpath is not a feature dc has: it has api 1, crawl 1, journey 1, auth 1, css 1, jq"
                + " 1, regex 1, xpath 1",
                diagnostic.message());
    }

    // a model whose uses does not name a language of its queries is an error at the query; a text never reads so,
    // since the parser refuses it at the word
    @Test
    void thatAQueryWhoseLanguageTheUsesDoesNotNameIsAnErrorAtItsPlace() {
        Specification read = TextModels.read("""
                specification QUERIES "queries" {
                  uses api 1, jq 1, xpath 1
                  topic "queries"

                  get start "https://api.example.test/items" {
                    items jq '.items[]' key xpath '/id' {
                      store entry
                    }
                  }
                }
                """);
        Specification model = new Specification(read.id(), read.name(), Map.of("api", FeatureVersion.of(1), "jq",
                FeatureVersion.of(1)), read.topic(), read.parameters(), read.source(), read.logins(),
                read.functions(), read.start());
        List<Diagnostic> diagnostics = CompiledModel.compile(model).diagnostics();
        assertEquals(List.of("spec.not-in-uses start#0:key language"), diagnostics.stream().map(diagnostic ->
                diagnostic.code() + " " + diagnostic.address() + " " + diagnostic.field()).toList());
    }
}
