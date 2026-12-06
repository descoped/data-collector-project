package io.descoped.dc.samples.engine;

import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.samples.functions.TestFunctions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The functions a deployment gives are called by the name of their provider and their own, and only those. The
 * provider, {@link TestFunctions}, is registered in this module's test resources, on the class path, as a deployment
 * registers its own. The test is here and not with the engine in data-collector-core: core's tests are patched into
 * its named module, where the service loader does not read {@code META-INF/services}.
 * <p>
 * Each test runs a text whose one request has a call in its path, and reads the path the source got.
 */
class FunctionsTest {

    static final String ORIGIN = "https://api.example.test";

    // one request, the blank a call in its path
    static final String SPECIFICATION = """
            specification FUNCTIONS "functions" {
              uses api 1, jq 1, sign 1
              topic "functions"

              get page "https://api.example.test/${%s}/items?page=2" {
              }
            }
            """;

    static Worker worker(PinSource source, String call) {
        return Worker.newBuilder()
                .specification(ExampleSpecifications.read("functions.dc", SPECIFICATION.formatted(call)))
                .configuration(Map.of("data.collector.http.hostMapping", ORIGIN + "=" + source.url()))
                .build();
    }

    // a function a provider gives is called by its name, with the values of its arguments
    @Test
    @Timeout(60)
    void thatACallCallsTheFunctionItsProviderGives() {
        try (PinSource source = new PinSource()) {
            worker(source, "sign.hmac('x')").run();
            assertEquals(List.of("GET /signed:x/items?page=2"), source.requests());
        }
    }

    // a function no provider gives is an error of the check: nothing runs, nothing is sent
    @Test
    @Timeout(60)
    void thatACallOfAFunctionNoProviderGivesIsAnErrorOfTheCheck() {
        try (PinSource source = new PinSource()) {
            PlanException failure = assertThrows(PlanException.class, () -> worker(source, "sign.getClass()"));
            assertEquals(List.of("function.unknown"),
                    failure.diagnostics().stream().map(Diagnostic::code).toList());
            assertEquals(List.of(), source.requests());
        }
    }

    // a call with another number of arguments than its function takes, as its provider says, is an error of the check
    @Test
    @Timeout(60)
    void thatACallWithTheWrongNumberOfArgumentsIsAnErrorOfTheCheck() {
        try (PinSource source = new PinSource()) {
            PlanException failure = assertThrows(PlanException.class, () -> worker(source, "sign.hmac('x', 'y')"));
            assertEquals(List.of("function.arguments"),
                    failure.diagnostics().stream().map(Diagnostic::code).toList());
            assertEquals("The call sign.hmac gives 2 arguments; the function takes 1",
                    failure.diagnostics().getFirst().message());
            assertEquals(List.of(), source.requests());
        }
    }

    // a function that throws fails the step, with a message that names the function and never what it threw
    @Test
    @Timeout(60)
    void thatAFunctionThatThrowsFailsTheStepWithoutItsMessage() {
        try (PinSource source = new PinSource()) {
            Worker worker = worker(source, "sign.fail('x')");
            RuntimeException failure = assertThrows(RuntimeException.class, worker::run);
            assertEquals("The call sign.fail in url failed with java.lang.IllegalStateException", failure.getMessage());
            assertFalse(String.valueOf(failure.getCause()).contains(TestFunctions.FAILURE));
            assertTrue(source.requests().isEmpty());
        }
    }

    // a dry run fills the source's URL once, as a run does: the limits it shows are what the text says of the host as
    // the dry run filled it in, never filled in again, so a function the URL calls is called once
    @Test
    @Timeout(60)
    void thatADryRunFillsTheSourceOnce() {
        String text = """
                specification FUNCTIONS "functions" {
                  uses api 1, sign 1
                  topic "functions"

                  source "https://api.example.test/${sign.hmac('x')}" {
                    limits {
                      at most 2 at once
                    }
                  }

                  get page "/items" {
                  }
                }
                """;
        TestFunctions.HMAC_CALLS.set(0);

        DryRun.Result result = DryRun.run(ExampleSpecifications.read("functions.dc", text), "page",
                new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/json")),
                        "{}".getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(), Map.of());

        assertNull(result.failure(), result.failure());
        assertEquals(1, TestFunctions.HMAC_CALLS.get(), "the source's URL is filled in once");
        assertEquals("api.example.test", result.limits().host());
        assertEquals(2, result.limits().atOnce());
    }
}
