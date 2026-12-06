package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A result holds its contract: a print result has a text or diagnostics, and a read result a model with its source
 * map or diagnostics; never both and never neither.
 */
class ResultsTest {

    private static final String TEXT = """
            specification S "s" {
              uses api 1
              topic "t"

              get f "u" {
                store f
              }
            }
            """;
    private static final List<Diagnostic> ONE = List.of(Diagnostic.error("print.test", null, null, "a mistake"));

    @Test
    void aPrintResultHasATextOrDiagnostics() {
        assertFalse(new PrintResult(TEXT, List.of()).hasErrors());
        assertTrue(new PrintResult(null, ONE).hasErrors());
        assertThrows(IllegalArgumentException.class, () -> new PrintResult(TEXT, ONE));
        assertThrows(IllegalArgumentException.class, () -> new PrintResult(null, List.of()));
    }

    @Test
    void aReadResultHasAModelWithItsSourceMapOrDiagnostics() {
        ReadResult read = Texts.valid(TEXT);
        Specification model = read.specification();
        SourceMap places = read.sourceMap();
        assertEquals(model, new ReadResult(model, List.of(), places).specification());
        assertTrue(new ReadResult(null, ONE, null).hasErrors());
        assertThrows(IllegalArgumentException.class, () -> new ReadResult(model, List.of(), null));
        assertThrows(IllegalArgumentException.class, () -> new ReadResult(null, List.of(), places));
        assertThrows(IllegalArgumentException.class, () -> new ReadResult(model, ONE, places));
        assertThrows(IllegalArgumentException.class, () -> new ReadResult(null, List.of(), null));
    }
}
