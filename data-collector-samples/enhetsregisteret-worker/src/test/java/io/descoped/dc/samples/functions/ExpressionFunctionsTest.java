package io.descoped.dc.samples.functions;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.core.el.ExpressionCompiler;
import io.descoped.dc.core.el.ExpressionScope;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Expression functions are reached by the name their provider registers, and only their public methods can be called.
 * The provider, {@link TestFunctions}, is registered in this module's test resources, on the class path, as a
 * deployment registers its own. The test is here and not with the engine in data-collector-core: core's tests are
 * patched into its named module, where the service loader does not read {@code META-INF/services}.
 */
class ExpressionFunctionsTest {

    @Test
    void thatExpressionsCallRegisteredFunctionsOnly() {
        ExpressionScope scope = ExpressionScope.of(ExecutionContext.empty());
        assertEquals("signed:x", ExpressionCompiler.expression("${sign.hmac('x')}").value(scope));
        try {
            assertNull(ExpressionCompiler.expression("${sign.getClass().getClassLoader()}").value(scope));
        } catch (RuntimeException _) {
            // refused
        }
    }
}
