package io.descoped.dc.core.value;

import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.function.ValueFunction;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.FunctionCall;
import io.descoped.dc.api.model.Literal;
import io.descoped.dc.api.model.Reference;
import io.descoped.dc.api.model.Setting;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.util.ConfigurationMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The rules of the values of a specification, called with plain values as the engine calls them.
 */
class ValuesTest {

    static final String FIELD = "url";
    static final String SECRET = "s3cr3t";

    // sign.hmac gives "signed:" and its argument; sign.args the arguments it got; sign.fail throws with a secret
    static FunctionProviders functions() {
        return FunctionProviders.of(List.of(provider("sign", Map.of(
                "hmac", arguments -> "signed:" + arguments.getFirst(),
                "args", arguments -> arguments.stream().map(argument -> argument == null ? "null"
                        : argument.getClass().getSimpleName() + ":" + argument).toList().toString(),
                "nothing", arguments -> null,
                "fail", arguments -> {
                    throw new IllegalStateException(SECRET);
                }))));
    }

    static FunctionProvider provider(String name, Map<String, ValueFunction> functions) {
        return new FunctionProvider() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public FeatureVersion version() {
                return FeatureVersion.of(1);
            }

            @Override
            public String meaning() {
                return "Functions of the tests.";
            }

            // the evaluation of a value does not count the arguments; the compile does
            @Override
            public Map<String, ProvidedFunction> functions() {
                Map<String, ProvidedFunction> provided = new LinkedHashMap<>();
                functions.forEach((function, code) -> provided.put(function, new ProvidedFunction("A function of"
                        + " the tests.", List.of(), "text", code)));
                return provided;
            }
        };
    }

    static Values values() {
        return Values.of(Map.of("token", SECRET, "page", "7"), functions());
    }

    // a text gives its plain text, and each ${name} the text of the name's value as ValueText writes it
    @Test
    void thatATemplateIsFilledWithTheTextOfEachName() {
        Map<String, Object> names = new LinkedHashMap<>();
        names.put("page", 2L);
        names.put("size", new BigDecimal("1.50"));
        names.put("open", true);
        assertEquals("/items?page=2&size=1.5&open=true",
                values().fillPublic(new Template("/items?page=${page}&size=${size}&open=${open}"), names, FIELD));
        assertEquals("plain", values().fillPublic(new Template("plain"), Map.of(), FIELD), "a text without a name");
        assertNull(values().fillPublic(null, Map.of(), FIELD));
    }

    // a null in a text fails with a message that names the field and the name, and no value of the text
    @Test
    void thatANullInATemplateNamesTheFieldAndTheName() {
        Map<String, Object> names = new HashMap<>();
        names.put("token", SECRET);
        names.put("nothing", null);
        Values values = values();
        Template header = new Template("Bearer ${token} ${nothing}");
        EvaluationException failure = assertThrows(EvaluationException.class,
                () -> values.fillPublic(header, names, "headers[Authorization]"));

        assertEquals("The name nothing in headers[Authorization] is null: a null cannot be written into a string",
                failure.getMessage());
        assertFalse(failure.getMessage().contains(SECRET));
    }

    // a value keeps its type: a whole number and a boolean are themselves, a text its text filled in
    @Test
    void thatALiteralIsItsValueAndATextIsText() {
        assertEquals(5L, values().value(new Literal(5L), Map.of(), FIELD));
        assertEquals(true, values().value(new Literal(true), Map.of(), FIELD));
        assertEquals("5", values().value(new Template("${n}"), Map.of("n", 5L), FIELD));
        assertEquals("5", values().fillPublic(new Literal(5L), Map.of(), FIELD), "as text, a literal is written as it is");
    }

    // a setting reads the configuration's key under data.collector.settings., and only there; a key that is not set is nothing, which a
    // text cannot hold
    @Test
    void thatASettingReadsTheSpecConfigurationOnly() {
        Map<String, String> configuration = Map.of("data.collector.settings.foo", "bar", "other", "x", "data.collector.settings.", "empty name");
        Map<String, String> settings = Values.settings(new ConfigurationMap(configuration));
        assertEquals(Map.of("foo", "bar"), settings);

        Values values = Values.of(settings, functions());
        assertEquals("bar", values.value(new Setting("foo"), Map.of(), FIELD));
        assertNull(values.value(new Setting("other"), Map.of(), FIELD), "a key outside data.collector.settings. is not a setting");
        assertNull(values.value(new Setting("missing"), Map.of(), FIELD));
        Setting missing = new Setting("missing");
        EvaluationException failure = assertThrows(EvaluationException.class,
                () -> values.fillPublic(missing, Map.of(), "parameters[base]"));
        assertEquals("The setting 'missing' in parameters[base] is not set: a null cannot be written into a string",
                failure.getMessage());
        assertEquals(Map.of(), Values.settings(null));
    }

    // a call gives what its function gives for its arguments, each with its type: a name its value, a whole number a
    // Long, a boolean a Boolean, a text a String, a setting its text or nothing
    @Test
    void thatACallGivesWhatItsFunctionGivesForItsArguments() {
        FunctionCall args = new FunctionCall("sign", "args", List.of(new Reference("page"), new Literal(2L),
                new Literal(false), new Template("x"), new Setting("page"), new Setting("missing")));

        assertEquals("[Integer:3, Long:2, Boolean:false, String:x, String:7, null]",
                values().value(args, Map.of("page", 3), FIELD));
        assertEquals("/signed:x/items", values().fillPublic(new Template("/${sign.hmac('x')}/items"), Map.of(), FIELD));
    }

    // a function that throws fails with a message that names the function and the class of what it threw, never its
    // message, and does not keep it as the cause; a call that returns nothing cannot be written into a text
    @Test
    void thatAFunctionThatThrowsFailsWithoutItsMessage() {
        Values values = values();
        Template fails = new Template("/${sign.fail(token)}");
        Map<String, Object> token = Map.of("token", SECRET);
        EvaluationException failure = assertThrows(EvaluationException.class, () -> values.fillPublic(fails, token, FIELD));
        assertEquals("The call sign.fail in url failed with java.lang.IllegalStateException", failure.getMessage());
        assertNull(failure.getCause());

        Template givesNothing = new Template("/${sign.nothing()}");
        EvaluationException nothing = assertThrows(EvaluationException.class,
                () -> values.fillPublic(givesNothing, Map.of(), FIELD));
        assertEquals("The call sign.nothing in url returns nothing: a null cannot be written into a string",
                nothing.getMessage());
    }

    // what a value reads, and the calls it makes
    @Test
    void thatTheNamesAndCallsOfAValueAreFound() {
        Value text = new Template("/${a}/${sign.hmac(b, setting 'c')}/${a}");
        assertEquals(Set.of("a", "b"), Values.names(text));
        assertEquals(List.of("sign.hmac"), Values.calls(text).stream()
                .map(call -> call.provider() + "." + call.function()).toList());
        assertTrue(Values.readsSetting(text));
        assertTrue(Values.readsSetting(new Setting("c")));
        assertFalse(Values.readsSetting(new Template("${c}")));
        assertEquals(Set.of(), Values.names(new Literal(1L)));
        assertEquals(List.of(), Values.calls(null));
    }

    // a dry run shows a name that is secret, a setting and a call as the mask
    @Test
    void thatAMaskedTextHidesSecretNamesSettingsAndCalls() {
        Map<String, Object> names = Map.of("token", SECRET, "page", 2L);
        assertEquals("/items?page=2&token=" + Masking.MASK + "&signed=" + Masking.MASK, Values.masked(
                new Template("/items?page=${page}&token=${token}&signed=${sign.hmac(page)}"), names,
                name -> name.equals("token"), "url"));
        assertEquals(Masking.MASK, Values.masked(new Setting("token"), names, name -> false, "url"));
        assertEquals("2", Values.masked(new Literal(2L), names, name -> false, "url"));
        Template host = new Template("https://${host}");
        EvaluationException unset = assertThrows(EvaluationException.class,
                () -> Values.masked(host, Map.of(), name -> false, "source.url"));
        assertEquals("The name host in source.url is not set", unset.getMessage());
    }

    // a number is a number of any type, or a text that reads as one
    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', textBlock = """
            10     | 10
            ' -2.5 ' | -2.5
            1e3    |
            abc    |
            ''     |
            """)
    void thatATextReadsAsANumberWhenItIsOne(String text, String number) {
        assertEquals(number == null ? null : new BigDecimal(number), Values.number(text));
    }

    // + n adds to a whole number of any type, or a text that reads as one, and gives a Long; nothing stays nothing,
    // with nothing to add the value is as it is, and anything else fails without showing the value
    @Test
    void thatAWholeNumberIsAddedToAWholeNumberOnly() {
        assertEquals(3L, Values.add(2, 1));
        assertEquals(3L, Values.add("2", 1));
        assertEquals(1L, Values.add(new BigDecimal("2.0"), -1));
        assertNull(Values.add(null, 1));
        assertEquals("x", Values.add("x", 0));
        List<Object> wrong = new ArrayList<>(List.of("x" + SECRET, 2.5, true));
        for (Object value : wrong) {
            IllegalArgumentException failure = assertThrows(IllegalArgumentException.class, () -> Values.add(value, 1));
            assertEquals("a whole number is added to a value that is not a whole number", failure.getMessage());
        }
        assertEquals("the sum is larger than a whole number can represent",
                assertThrows(IllegalArgumentException.class, () -> Values.add(Long.MAX_VALUE, 1)).getMessage());
    }

    // two providers of one name, a name that is not one, and a name the language takes, are refused
    @Test
    void thatTheProvidersAreChecked() {
        FunctionProvider sign = provider("sign", Map.of("hmac", arguments -> "x"));
        List<FunctionProvider> twice = List.of(sign, sign);
        assertEquals("Two function providers use the name 'sign'", assertThrows(IllegalStateException.class,
                () -> FunctionProviders.of(twice)).getMessage());
        List<FunctionProvider> notAName = List.of(provider("a.b", Map.of()));
        assertThrows(IllegalStateException.class, () -> FunctionProviders.of(notAName));
        List<FunctionProvider> functionNotAName = List.of(provider("a", Map.of("x y", arguments -> "x")));
        assertThrows(IllegalStateException.class, () -> FunctionProviders.of(functionNotAName));
        // no feature takes a word of the core or of another feature, or the name of one dc builds in
        for (String taken : List.of("items", "topic", "uses", "body", "api", "core", "fetch")) {
            List<FunctionProvider> named = List.of(provider(taken, Map.of()));
            IllegalStateException refused = assertThrows(IllegalStateException.class,
                    () -> FunctionProviders.of(named), taken);
            assertTrue(refused.getMessage().contains("is a keyword of the language"), refused.getMessage());
        }

        FunctionProviders providers = functions();
        assertEquals(List.of("sign"), providers.providers());
        assertTrue(providers.hasProvider("sign"));
        assertNull(providers.find("sign", "getClass"));
        assertNull(providers.find("other", "hmac"));
    }
}
