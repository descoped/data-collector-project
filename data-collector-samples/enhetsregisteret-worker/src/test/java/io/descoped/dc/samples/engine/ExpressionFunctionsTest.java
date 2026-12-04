package io.descoped.dc.samples.engine;

import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.samples.functions.TestFunctions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Expression functions are reached by the name their provider registers, and only their public methods can be called.
 * The provider, {@link TestFunctions}, is registered in this module's test resources, on the class path, as a
 * deployment registers its own. The test is here and not with the engine in data-collector-core: core's tests are
 * patched into its named module, where the service loader does not read {@code META-INF/services}.
 * <p>
 * Each test runs a text whose one request has an expression in its path, and reads the path the source got.
 */
class ExpressionFunctionsTest {

    static final String ORIGIN = "https://api.example.test";

    // one request, the blank an expression in its path
    static final String SPECIFICATION = """
            specification FUNCTIONS "functions" {
              topic "functions"

              get page "https://api.example.test/${%s}/items?page=2" {
              }
            }
            """;

    static Worker worker(PinSource source, String expression) {
        return Worker.newBuilder()
                .specification(ExampleSpecifications.read("functions.dc", SPECIFICATION.formatted(expression)))
                .configuration(Map.of("data.collector.http.hostMapping", ORIGIN + "=" + source.url()))
                .build();
    }

    // a registered function is called by its name. The sandbox does not let an expression reach the class of the
    // functions' object: the expression is null, which cannot be written into the URL, so that run fails before it
    // sends anything
    @Test
    @Timeout(60)
    void thatExpressionsCallRegisteredFunctionsOnly() {
        try (PinSource source = new PinSource()) {
            worker(source, "sign.hmac('x')").run();
            assertEquals(List.of("GET /signed:x/items?page=2"), source.requests());
        }
        try (PinSource source = new PinSource()) {
            Worker worker = worker(source, "sign.getClass().getClassLoader()");
            RuntimeException failure = assertThrows(RuntimeException.class, worker::run);
            assertEquals("The expression ${sign.getClass().getClassLoader()} in url is null: a null cannot be written into a text",
                    failure.getMessage());
            assertEquals(List.of(), source.requests());
        }
    }
}
