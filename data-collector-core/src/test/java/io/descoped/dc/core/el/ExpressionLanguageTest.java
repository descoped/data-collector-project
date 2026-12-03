package io.descoped.dc.core.el;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.context.ExecutionContext;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ExpressionLanguageTest {

    @Test
    void testSimpleExpression() {
        String expr = "${a-b}";

        Map<String, Object> variables = new LinkedHashMap<>();
        variables.put("a", "1");
        variables.put("b", "2");
        ExpressionScope scope = ExpressionScope.of(new ExecutionContext.Builder().variables(variables).build());
        Object result = ExpressionCompiler.expression(expr).value(scope);
        System.out.printf("%s%n", result);
        assertEquals(-1, ((Number) result).intValue());
    }

    @Test
    void testCustomContext() {
        ExecutionContext context = ExecutionContext.empty();
        Map<String, String> map = new LinkedHashMap<>();
        map.put("spec.foo.bar", "bar");
        ConfigurationMap config = new ConfigurationMap(map);
        context.services().register(ConfigurationMap.class, config);
        Object result = ExpressionCompiler.expression("ENV.'foo.bar'").value(ExpressionScope.of(context));
        System.out.printf("eval: %s", result);
        assertEquals("bar", result);
    }

    @Test
    void testConvertDateToEpoc() {
        TemporalAccessor ta = DateTimeFormatter.ISO_DATE_TIME.parse("2020-10-05T00:00:00.000Z");
        long epochSecond = LocalDateTime.from(ta).toEpochSecond(ZoneOffset.UTC);

        ExecutionContext context = ExecutionContext.empty();
        Map<String, String> map = new LinkedHashMap<>();
        map.put("spec.datePosition", "2020-10-05T00:00:00.000Z");
        ConfigurationMap config = new ConfigurationMap(map);
        context.services().register(ConfigurationMap.class, config);
        Object result = ExpressionCompiler.expression("${convert.utcDateToEpoc(ENV.datePosition)}").value(ExpressionScope.of(context));
        System.out.printf("eval: %s", result);
        assertEquals(Long.valueOf(epochSecond), result);
    }

    // moved from the enhetsregisteret sample (SimpleEnhetregisterUpdatesTest), which tested the engine, not the sample
    @Test
    void thatNullELValueIsSupported() {
        {
            ExecutionContext context = ExecutionContext.empty();
            Map<String, String> map = new LinkedHashMap<>();
            map.put("spec.updateId", null);
            ConfigurationMap config = new ConfigurationMap(map);
            context.services().register(ConfigurationMap.class, config);
            Object result = ExpressionCompiler.expression("${ENV.updateId == null ? \"empty\" : ENV.updateId}").value(ExpressionScope.of(context));
            System.out.printf("eval: %s%n", result);
            assertEquals("empty", result);
        }
        {
            ExecutionContext context = ExecutionContext.empty();
            Map<String, String> map = new LinkedHashMap<>();
            map.put("spec.updateId", "1");
            ConfigurationMap config = new ConfigurationMap(map);
            context.services().register(ConfigurationMap.class, config);
            Object result = ExpressionCompiler.expression("${ENV.updateId == null ? \"empty\" : ENV.updateId}").value(ExpressionScope.of(context));
            System.out.printf("eval: %s%n", result);
            assertEquals("1", result);
        }
    }
}
