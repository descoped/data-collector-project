package io.descoped.dc.server.specification;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * What the uses line lacks is at the line: the parser reports a word of a feature the line does not name, so a model
 * without {@code api} is made by hand from a text that has it, as a caller of the check may give one.
 */
class DiagnosticPlacesTest {

    static final String TEXT = """
            specification lacking "a specification" {
              uses api 1
              topic "lacking"

              get list "http://localhost/list" {
              }
            }
            """;

    @Test
    void thatWhatTheUsesLineLacksIsAtTheLine() {
        ReadResult read = SpecificationReader.read("/lacking.dc", TEXT);
        assertEquals(List.of(), read.diagnostics());
        Specification model = read.specification();
        Specification withoutApi = new Specification(model.id(), model.name(), Map.of(), model.topic(),
                model.parameters(), model.source(), model.identities(), model.logins(), model.functions(),
                model.start());

        List<Diagnostic> placed = DiagnosticPlaces.of(SpecificationCheck.of(withoutApi), read.sourceMap());

        assertEquals(1, placed.size(), placed::toString);
        assertEquals("spec.not-in-uses", placed.getFirst().code());
        assertEquals("uses", placed.getFirst().field());
        assertEquals(new Diagnostic.Origin("/lacking.dc", 2, 3), placed.getFirst().origin());
    }
}
