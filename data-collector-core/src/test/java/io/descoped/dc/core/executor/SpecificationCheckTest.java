package io.descoped.dc.core.executor;

import io.descoped.dc.api.ModelDump;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The check of the model of a specification, and a worker built from a model: the checks on the model and the
 * lowering come first, with addresses in the model's terms, and the compile of the nodes after, with addresses in the
 * nodes' terms; the builder refuses what the check finds an error in, with the same diagnostics.
 */
class SpecificationCheckTest {

    // an unreachable function, the checks' warning, and an expression that does not parse, the compile's error
    static final String WARNING_AND_ERROR = """
            specification checked "a warning and an error" {
              topic "checked"

              get list "http://localhost/list?from=${}" {
              }

              get unused "http://localhost/unused" {
              }
            }
            """;

    // a call of a function the specification does not have, the checks' error; the expression is not compiled
    static final String CALL_OF_NOTHING = """
            specification refused "a call of nothing" {
              topic "refused"

              get list "http://localhost/list?from=${}" {
                call missing()
              }
            }
            """;

    static Specification model(String text) {
        ReadResult read = SpecificationReader.read("test.dc", text);
        assertEquals(List.of(), read.diagnostics());
        return read.specification();
    }

    static List<String> codes(List<Diagnostic> diagnostics) {
        return diagnostics.stream().map(Diagnostic::code).toList();
    }

    @TestFactory
    Stream<DynamicTest> everyExampleChecksWithNoDiagnostic() {
        return SpecificationSource.documents().stream().map(document -> DynamicTest.dynamicTest(
                document.getFileName().toString(), () -> {
                    SpecificationCheck check = SpecificationCheck.of(SpecificationSource.model(document));
                    assertEquals(List.of(), check.diagnostics());
                    assertEquals(ModelDump.dump(SpecificationSource.lowered(document)),
                            ModelDump.dump(check.specification()));
                }));
    }

    @Test
    void theDiagnosticsOfTheModelComeFirstAndTheCompileAfter() {
        SpecificationCheck check = SpecificationCheck.of(model(WARNING_AND_ERROR));

        assertTrue(check.hasErrors());
        assertEquals(List.of(ModelCheckCodes.UNREACHABLE_FUNCTION), codes(check.modelDiagnostics()));
        assertEquals(Diagnostic.Severity.WARNING, check.modelDiagnostics().getFirst().severity());
        assertEquals(List.of("expression.syntax"), codes(check.compileDiagnostics()));
        assertEquals("list", check.compileDiagnostics().getFirst().address().toString());
        assertEquals("url", check.compileDiagnostics().getFirst().field());
        assertEquals(List.of(ModelCheckCodes.UNREACHABLE_FUNCTION, "expression.syntax"), codes(check.diagnostics()));
    }

    @Test
    void anErrorOfTheModelStopsTheCheckBeforeTheCompile() {
        SpecificationCheck check = SpecificationCheck.of(model(CALL_OF_NOTHING));

        assertTrue(check.hasErrors());
        assertEquals(List.of(ModelCheckCodes.UNKNOWN_FUNCTION), codes(check.diagnostics()));
        assertEquals(check.diagnostics(), check.modelDiagnostics());
        assertEquals(List.of(), check.compileDiagnostics());
        assertNull(check.specification());
        assertNull(check.plan());
    }

    @Test
    void aCheckOfNodesHasNoDiagnosticOfAModel() {
        SpecificationCheck check = SpecificationCheck.of(SpecificationSource.lowered(SpecificationSource.PAGE_TEST));

        assertFalse(check.hasErrors());
        assertEquals(List.of(), check.modelDiagnostics());
        assertEquals(check.diagnostics(), check.compileDiagnostics());
    }

    @Test
    void theBuilderRefusesAModelWithTheDiagnosticsOfTheCheck() {
        for (String text : List.of(WARNING_AND_ERROR, CALL_OF_NOTHING)) {
            Specification model = model(text);
            Worker.WorkerBuilder builder = Worker.newBuilder().specification(model);

            PlanException refused = assertThrows(PlanException.class, builder::build);

            assertEquals(SpecificationCheck.of(model).diagnostics(), refused.diagnostics());
        }
    }

    @Test
    void theBuilderBuildsAWorkerOfAModel() {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.model(SpecificationSource.PAGE_TEST));
        Worker worker = builder.build();

        assertNull(builder.getSpecification(), "the builder holds the model, not nodes");
        assertEquals("TEST", worker.getSpecificationId());
        assertEquals("paging", worker.getSpecificationName());
        assertEquals("topic", worker.topic());
    }
}
