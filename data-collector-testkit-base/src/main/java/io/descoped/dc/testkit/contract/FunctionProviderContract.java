package io.descoped.dc.testkit.contract;

import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.function.ValueFunction;
import io.descoped.dc.testkit.log.CapturedLog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What every function provider does, as tests: a provider's test class extends it, gives the provider and a call of
 * each of its functions, and passes. dc relies on it in this way:
 * <ul>
 *     <li><b>Names and arity known before a run.</b> dc reads the provider's name, version and functions once, and
 *     refuses a call that gives another number of arguments than a function has before any run
 *     ({@code function.arguments}); so the provider's name and its functions' names are names of the text, the same
 *     each time they are asked, each function says what it does, takes and gives, and none takes a {@code key}, which
 *     only a signer takes.</li>
 *     <li><b>The arguments as given.</b> A function is called with the values of a call, in order and each of its type,
 *     in a list it cannot change, and works with them as they are.</li>
 *     <li><b>A secret never in a message.</b> A value a function is given may be a secret, and what it makes of one
 *     is a secret: neither is ever in a line the provider logs (all its levels are read, {@link CapturedLog}) or in a
 *     failure's message or its causes'. dc does not show a function's failure either, but a provider's own log is out
 *     of its reach.</li>
 *     <li><b>Safe on many threads.</b> The providers are loaded once and serve every run and every item at once: a
 *     function called on many threads gives each call its own result.</li>
 * </ul>
 * A function that fails for every call says so with {@link Call#failing}: its calls are then held to fail, with no
 * secret in the failure.
 */
public abstract class FunctionProviderContract {

    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");
    private static final int THREADS = 8;
    private static final int CALLS = 50;
    // a result shorter than this is not read for in the log: it is too short to tell from other text
    private static final int SECRET_LENGTH = 8;

    /**
     * Creates the contract's tests.
     */
    protected FunctionProviderContract() {
        // the subclass gives the provider and its calls
    }

    /**
     * A call of a function: the values of its arguments, in order, and whether the function fails on them.
     *
     * @param arguments the values, each of its argument's type; a list that may hold {@code null}
     * @param fails     whether the call fails
     */
    public record Call(List<Object> arguments, boolean fails) {

        /**
         * Creates the call; the arguments are copied.
         *
         * @param arguments the values
         * @param fails     whether the call fails
         */
        public Call {
            arguments = Collections.unmodifiableList(new ArrayList<>(arguments));
        }

        /**
         * A call that gives a value.
         *
         * @param arguments the values of the arguments, in order
         * @return the call
         */
        public static Call of(Object... arguments) {
            return new Call(Arrays.asList(arguments), false);
        }

        /**
         * A call that fails.
         *
         * @param arguments the values of the arguments, in order
         * @return the call
         */
        public static Call failing(Object... arguments) {
            return new Call(Arrays.asList(arguments), true);
        }
    }

    /**
     * The provider.
     *
     * @return a new instance of the provider, as the service loader makes it
     */
    protected abstract FunctionProvider provider();

    /**
     * A call of a function, whose text arguments hold a secret where the function takes text.
     *
     * @param function the name of the function
     * @param secret   the secret
     * @return the call
     */
    protected abstract Call call(String function, String secret);

    /**
     * Whether the function gives the same value for the same arguments, as most do; one that gives a new value each
     * call (a time, a number used once) answers {@code false}.
     *
     * @param function the name of the function
     * @return {@code true} when it does
     */
    protected boolean sameForSameArguments(String function) {
        return true;
    }

    /**
     * The loggers the functions log under, which the contract reads, at every level, for a secret: those of the
     * libraries they use, besides the provider's own.
     *
     * @return the names of the loggers; the package of the provider by default
     */
    protected List<String> loggers() {
        return List.of(provider().getClass().getPackageName());
    }

    /**
     * The provider's name is a name of the text; its version, meaning and functions are given, the same each time
     * they are asked; each function says what it does, takes and gives, and takes no key.
     */
    @Test
    public void thatTheProviderSaysWhatItGives() {
        FunctionProvider provider = provider();
        assertTrue(provider.name() != null && NAME.matcher(provider.name()).matches(),
                () -> "the name is valid in a specification: " + provider.name());
        assertNotNull(provider.version(), "a version");
        assertFalse(blank(provider.meaning()), "a meaning");
        Map<String, ProvidedFunction> functions = provider.functions();
        assertFalse(functions == null || functions.isEmpty(), "a provider returns functions");
        assertEquals(shapes(functions), shapes(provider.functions()),
                "the functions are the same each time they are requested");
        functions.forEach((name, function) -> {
            assertTrue(name != null && NAME.matcher(name).matches(), () -> "a function's name is a name: " + name);
            assertNotNull(function, () -> "the function " + name);
            assertFalse(blank(function.meaning()), () -> "the function " + name + " states what it does");
            assertFalse(blank(function.gives()), () -> "the function " + name + " states what it returns");
            Set<String> arguments = new HashSet<>();
            for (ProvidedFunction.Argument argument : function.arguments()) {
                assertFalse(blank(argument.name()), () -> "an argument of " + name + " has a name");
                assertTrue(arguments.add(argument.name()), () -> "an argument of " + name + " is named once");
                assertNotEquals(ArgumentType.KEY, argument.type(), () -> "only a signer takes a key: " + name);
            }
        });
    }

    /**
     * Each function takes the values of a call as they are given, as many as it has arguments and each of its type,
     * in a list it cannot change, and gives the same for the same values when it says so.
     */
    @Test
    @Timeout(60)
    public void thatAFunctionTakesItsArgumentsAsGiven() {
        String secret = Leaks.secret();
        provider().functions().forEach((name, function) -> {
            Call call = call(name, secret);
            assertEquals(function.arguments().size(), call.arguments().size(),
                    () -> "the test calls " + name + " with as many values as it has arguments");
            for (int i = 0; i < call.arguments().size(); i++) {
                assertOfType(name, function.arguments().get(i), call.arguments().get(i));
            }
            if (call.fails()) {
                ValueFunction code = function.code();
                List<Object> arguments = call.arguments();
                assertThrows(RuntimeException.class, () -> code.apply(arguments),
                        () -> "the call of " + name + " fails");
                return;
            }
            Object value = apply(name, function, call);
            if (sameForSameArguments(name)) {
                assertEquals(value, apply(name, function, call), () -> name + " returns the same for the same values");
            }
        });
    }

    private static Object apply(String name, ProvidedFunction function, Call call) {
        try {
            return function.code().apply(call.arguments());
        } catch (RuntimeException e) {
            return fail("the call of " + name + " failed with " + e.getClass().getName(), e);
        }
    }

    // a value as dc gives it for an argument of the type: a String, a Long, a Boolean, or null where it may be
    private static void assertOfType(String function, ProvidedFunction.Argument argument, Object value) {
        boolean ofType = switch (argument.type()) {
            case TEXT -> value == null || value instanceof String;
            case WHOLE_NUMBER -> value instanceof Long;
            case BOOLEAN -> value instanceof Boolean;
            case ANY -> true;
            case KEY -> false;
        };
        assertTrue(ofType, () -> "the test gives the argument " + argument.name() + " of " + function
                + " a value of its type, " + argument.type().written());
    }

    /**
     * A value a function is given, a secret, and what it gives for it, are never in a line the provider logs, nor in
     * the message of a failure or its causes'.
     */
    @Test
    @Timeout(60)
    public void thatASecretIsNeverInAMessage() {
        String secret = Leaks.secret();
        FunctionProvider provider = provider();
        List<String> secrets = new ArrayList<>();
        secrets.add(secret);
        try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new))) {
            List<RuntimeException> failures = new ArrayList<>();
            provider.functions().forEach((name, function) -> {
                Call call = call(name, secret);
                try {
                    Object value = function.code().apply(call.arguments());
                    if (value instanceof String text && text.length() >= SECRET_LENGTH) {
                        secrets.add(text);
                    }
                } catch (RuntimeException e) {
                    failures.add(e);
                }
            });
            failures.forEach(failure -> Leaks.assertNotShown(failure, secrets, "a call that fails"));
            Leaks.assertNotLogged(log, secrets);
        }
    }

    /**
     * Each function called on many threads at once gives each call its own result.
     *
     * @throws Exception when a thread cannot be waited for
     */
    @Test
    @Timeout(120)
    public void thatAFunctionIsSafeOnManyThreads() throws Exception {
        FunctionProvider provider = provider();
        Map<String, ProvidedFunction> functions = provider.functions();
        Concurrently.run(THREADS, _ -> {
            String secret = Leaks.secret();
            for (int i = 0; i < CALLS; i++) {
                for (Map.Entry<String, ProvidedFunction> function : functions.entrySet()) {
                    String name = function.getKey();
                    Call call = call(name, secret);
                    if (call.fails()) {
                        ValueFunction code = function.getValue().code();
                        List<Object> arguments = call.arguments();
                        assertThrows(RuntimeException.class, () -> code.apply(arguments));
                        continue;
                    }
                    Object value = apply(name, function.getValue(), call);
                    if (sameForSameArguments(name)) {
                        assertEquals(apply(name, function.getValue(), call), value,
                                () -> name + " returns each thread its own result");
                    }
                }
            }
        });
    }

    // what dc reads of each function before a run: what it does, takes and gives, by its name
    private static Map<String, List<Object>> shapes(Map<String, ProvidedFunction> functions) {
        Map<String, List<Object>> shapes = new LinkedHashMap<>();
        functions.forEach((name, function) -> shapes.put(name, function == null ? null
                : List.of(function.meaning(), function.arguments(), function.gives())));
        return shapes;
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }
}
