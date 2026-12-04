package io.descoped.dc.core.executor;

import io.descoped.dc.api.ModelDump;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.plan.StepAddress;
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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The check of the model of a specification, and a worker built from a model: the checks on the model and the
 * lowering come first, with addresses in the model's terms, and the compile of the nodes after, with addresses in the
 * nodes' terms; the builder refuses what the check finds an error in, with the same diagnostics. On the engine that
 * runs the model ({@code -Ddc.engine=model}) the check is the compile of the model: no lowering and no plan, and
 * every diagnostic, also of a text, is one of the model.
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
                    if (EngineSwitch.runsTheModel()) {
                        assertNull(check.specification(), "nothing is lowered");
                        assertNotNull(check.compiledModel());
                    } else {
                        assertEquals(ModelDump.dump(SpecificationSource.lowered(document)),
                                ModelDump.dump(check.specification()));
                    }
                }));
    }

    @Test
    void theDiagnosticsOfTheModelComeFirstAndTheCompileAfter() {
        SpecificationCheck check = SpecificationCheck.of(model(WARNING_AND_ERROR));

        assertTrue(check.hasErrors());
        assertEquals(Diagnostic.Severity.WARNING, check.modelDiagnostics().getFirst().severity());
        assertEquals(List.of(ModelCheckCodes.UNREACHABLE_FUNCTION, "expression.syntax"), codes(check.diagnostics()));
        Diagnostic expression = check.diagnostics().getLast();
        assertEquals("list", expression.address().toString());
        assertEquals("url", expression.field());
        if (EngineSwitch.runsTheModel()) {
            // the compile of the model: every diagnostic is one of the model
            assertEquals(check.diagnostics(), check.modelDiagnostics());
            assertEquals(List.of(), check.compileDiagnostics());
        } else {
            assertEquals(List.of(ModelCheckCodes.UNREACHABLE_FUNCTION), codes(check.modelDiagnostics()));
            assertEquals(List.of("expression.syntax"), codes(check.compileDiagnostics()));
        }
    }

    // a text in a step: today's path names the node it was lowered to, the compile of the model the store's key
    @Test
    void aTextOfAStepHasTheAddressOfItsPartOfTheModelOnTheEngineThatRunsTheModel() {
        SpecificationCheck check = SpecificationCheck.of(model("""
                specification nested "a wrong key" {
                  topic "nested"

                  get list "http://localhost/list" {
                    items jq '.items[]' key jq '.id' {
                      store "${id +}"
                    }
                  }
                }
                """));

        assertEquals(List.of("expression.syntax"), codes(check.diagnostics()));
        Diagnostic key = check.diagnostics().getFirst();
        if (EngineSwitch.runsTheModel()) {
            assertEquals(StepAddress.of("list").step("steps", 0).step("steps", 0), key.address());
            assertEquals("key", key.field());
            assertNull(check.plan(), "no plan is made");
        } else {
            assertEquals("list#1.0", key.address().toString());
            assertEquals("contentKey", key.field());
            assertNotNull(check.plan());
        }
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
