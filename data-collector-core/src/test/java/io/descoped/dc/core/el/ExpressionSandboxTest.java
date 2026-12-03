package io.descoped.dc.core.el;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.context.ExecutionContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Expressions are evaluated in a sandbox: only the allow-list can be called, and ENV holds only the spec.* keys.
 */
class ExpressionSandboxTest {

    static ExpressionScope scope(Map<String, Object> variables, Map<String, String> configuration) {
        ExecutionContext context = new ExecutionContext.Builder().variables(variables).build();
        context.services().register(ConfigurationMap.class, new ConfigurationMap(configuration));
        return ExpressionScope.of(context);
    }

    static ExpressionScope scope() {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("position", "41");
        variables.put("name", "abc");
        variables.put("list", List.of("a", "b"));
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("spec.ssb.client.id", "client");
        configuration.put("rawdata.encryption.key", "secret-key");
        configuration.put("http.authentication.bearer.token", "token");
        return scope(variables, configuration);
    }

    static Object value(String text) {
        return ExpressionCompiler.expression(text).value(scope());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "${''.class.forName('java.lang.Runtime')}",
            "${''.getClass().forName('java.lang.Runtime').getRuntime().exec('id')}",
            "${new('java.lang.ProcessBuilder', 'id')}",
            "${cast.getClass().getClassLoader()}",
            "${contentStream.getClass()}",
            "${name.getClass().forName('java.lang.System').exit(1)}",
            "${list.getClass()}",
            "${ENV.getClass()}",
    })
    void thatClassesAndConstructorsCannotBeReached(String expression) {
        // the call is not made: the expression fails, or gives null as navigation through null does
        try {
            assertNull(value(expression), expression);
        } catch (RuntimeException _) {
            // refused
        }
    }

    @Test
    void thatJavaUtilSubpackagesAreClosed() {
        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("concurrent", new java.util.concurrent.ConcurrentHashMap<>(Map.of("a", "b")));
        variables.put("map", new LinkedHashMap<>(Map.of("a", "b")));
        ExpressionScope scope = scope(variables, Map.of());
        assertEquals("b", ExpressionCompiler.expression("${map.get('a')}").value(scope));
        try {
            assertNull(ExpressionCompiler.expression("${concurrent.get('a')}").value(scope));
        } catch (RuntimeException _) {
            // refused
        }
    }

    @Test
    void thatEnvHoldsOnlyTheSpecKeys() {
        assertEquals("client", value("${ENV.'ssb.client.id'}"));
        assertNull(value("${ENV.'rawdata.encryption.key'}"));
        assertNull(value("${ENV.'spec.ssb.client.id'}"));
        assertNull(value("${ENV.'http.authentication.bearer.token'}"));
        assertEquals(Map.of("ssb.client.id", "client"),
                Sandbox.environment(Map.of("spec.ssb.client.id", "client", "spec.", "x", "other", "y")));
    }

    @Test
    void thatWhatSpecificationsUseStillWorks() {
        assertEquals(42L, value("${cast.toLong(position) + 1}"));
        assertEquals(true, value("${position == '41'}"));
        assertEquals(3, value("${name.length()}"));
        assertEquals("ABC", value("${name.toUpperCase()}"));
        assertEquals(2, value("${list.size()}"));
        assertEquals("b", value("${list[1]}"));
        assertEquals("p-41-client", ExpressionCompiler.template("p-${position}-${ENV.'ssb.client.id'}").text(scope(), "url"));
    }
}
