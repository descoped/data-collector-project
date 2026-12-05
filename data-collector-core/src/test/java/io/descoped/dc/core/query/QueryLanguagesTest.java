package io.descoped.dc.core.query;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.compile.CompiledModel;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The query languages are found by their names among the providers: core's jq, xpath and regex, and css from
 * data-collector-query-css, which the tests have. A name two providers give, or one that is not a name of the text or
 * is a term of a query, is refused; a query whose language no provider has is an error at its place.
 */
class QueryLanguagesTest {

    // a language that is only a name
    record Named(String name) implements QueryLanguage {

        @Override
        public String title() {
            return name + " query";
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
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> QueryLanguages.of(List.of(new Named("html"), new Named("html"))));
        assertTrue(failure.getMessage().startsWith("Two query languages are named html: "), failure.getMessage());
    }

    @Test
    void thatANameTheTextCannotWriteIsRefused() {
        for (String name : List.of("", "1st", "a b", "a.b", "body", "json-items", "xml-items")) {
            IllegalStateException failure = assertThrows(IllegalStateException.class,
                    () -> QueryLanguages.of(List.of(new Named(name))), name);
            assertTrue(failure.getMessage().contains(": " + name + " ("), failure.getMessage());
        }
        assertEquals(Set.of("html-5", "_x"), QueryLanguages.of(List.of(new Named("html-5"), new Named("_x"))).names());
    }

    // the language is named in the message, which says which languages dc has; the query's text is not
    @Test
    void thatAQueryWhoseLanguageNoProviderHasIsAnErrorAtItsPlace() {
        List<Diagnostic> diagnostics = CompiledModel.compile(TextModels.read("""
                specification QUERIES "queries" {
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
        assertEquals("query.unknown-language", diagnostic.code());
        assertEquals("start#0:key", diagnostic.address().toString());
        assertEquals("language", diagnostic.field());
        assertEquals("The query language jsonpath is not one dc has: css, jq, regex, xpath", diagnostic.message());
    }
}
