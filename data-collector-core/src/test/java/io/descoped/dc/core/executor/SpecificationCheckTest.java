package io.descoped.dc.core.executor;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.SpecificationSource;
import io.descoped.dc.core.compile.FunctionCodes;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The check of the model of a specification, and a worker built from a model: the check is the compile of the model,
 * the checks on the model first, and every diagnostic, also of a text, has an address in the model's terms; the
 * builder refuses what the check finds an error in, with the same diagnostics.
 */
class SpecificationCheckTest {

    // an unreachable function, the checks' warning, and a call of a function no provider gives, the compile's error
    static final String WARNING_AND_ERROR = """
            specification checked "a warning and an error" {
              topic "checked"

              get list "http://localhost/list?from=${sign.hmac()}" {
              }

              get unused "http://localhost/unused" {
              }
            }
            """;

    // a call of a function the specification does not have, the checks' error; the call in the URL is not compiled
    static final String CALL_OF_NOTHING = """
            specification refused "a call of nothing" {
              topic "refused"

              get list "http://localhost/list?from=${sign.hmac()}" {
                call missing()
              }
            }
            """;

    // a store's key that calls a function no provider gives, in a step under the items
    static final String NESTED = """
            specification nested "a wrong key" {
              topic "nested"

              get list "http://localhost/list" {
                items jq '.items[]' key jq '.id' {
                  store "${sign.hmac(id)}"
                }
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
                }));
    }

    @Test
    void theDiagnosticsOfTheChecksComeFirstAndTheCompileOfTheTextsAfter() {
        SpecificationCheck check = SpecificationCheck.of(model(WARNING_AND_ERROR));

        assertTrue(check.hasErrors());
        assertEquals(Diagnostic.Severity.WARNING, check.diagnostics().getFirst().severity());
        assertEquals(List.of(ModelCheckCodes.UNREACHABLE_FUNCTION, FunctionCodes.UNKNOWN), codes(check.diagnostics()));
        Diagnostic call = check.diagnostics().getLast();
        assertEquals("list", call.address().toString());
        assertEquals("url", call.field());
    }

    // a text in a step has the address of the part of the model that holds it: the store's key
    @Test
    void aTextOfAStepHasTheAddressOfItsPartOfTheModel() {
        SpecificationCheck check = SpecificationCheck.of(model(NESTED));

        assertEquals(List.of(FunctionCodes.UNKNOWN), codes(check.diagnostics()));
        Diagnostic key = check.diagnostics().getFirst();
        assertEquals(StepAddress.of("list").step("steps", 0).step("steps", 0), key.address());
        assertEquals("key", key.field());
    }

    @Test
    void anErrorOfTheModelStopsTheCheckBeforeTheCompile() {
        SpecificationCheck check = SpecificationCheck.of(model(CALL_OF_NOTHING));

        assertTrue(check.hasErrors());
        assertEquals(List.of(ModelCheckCodes.UNKNOWN_FUNCTION), codes(check.diagnostics()));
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

        assertEquals("TEST", worker.getSpecificationId());
        assertEquals("paging", worker.getSpecificationName());
        assertEquals("topic", worker.topic());
    }
}
