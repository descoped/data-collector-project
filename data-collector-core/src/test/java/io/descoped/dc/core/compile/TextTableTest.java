package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.api.query.CompiledQuery;
import io.descoped.dc.api.query.QueryLanguage;
import io.descoped.dc.core.query.QueryLanguages;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A provider's compile that fails with anything but a {@code QuerySyntaxException} is a {@code query.syntax} error at
 * the query's place, never an exception out of the check, and its message names the failure's class only, never what
 * the provider's message says.
 */
class TextTableTest {

    // a language whose compile fails as a provider with a defect would
    static final class Failing implements QueryLanguage {

        @Override
        public String name() {
            return "failing";
        }

        @Override
        public String title() {
            return "failing query";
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
            throw new IllegalStateException("a message that may hold anything: secret");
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
    void thatACompileThatFailsIsASyntaxErrorAtTheQuery() {
        Failing failing = new Failing();
        TextTable table = new TextTable(QueryLanguages.of(List.of(failing)));
        StepAddress at = StepAddress.of("start").step("steps", 0).part("split");

        table.query(at, failing, "a b");
        table.split(at, new LanguageQuery("failing", "a b", null, Map.of()));

        List<Diagnostic> diagnostics = table.diagnostics();
        assertEquals(1, diagnostics.size(), diagnostics::toString);
        Diagnostic diagnostic = diagnostics.getFirst();
        assertEquals("query.syntax", diagnostic.code());
        assertEquals(at, diagnostic.address());
        assertEquals("text", diagnostic.field());
        assertNull(diagnostic.range());
        assertEquals("The failing query \"a b\" does not compile: the language failed with"
                + " java.lang.IllegalStateException", diagnostic.message());
        assertFalse(diagnostic.message().contains("secret"));
        assertTrue(table.queries().texts("failing").isEmpty());
    }
}
