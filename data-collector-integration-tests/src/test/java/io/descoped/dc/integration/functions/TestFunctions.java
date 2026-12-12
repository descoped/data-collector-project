package io.descoped.dc.integration.functions;

import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ProvidedFunction;
import io.descoped.dc.api.model.FeatureVersion;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Gives the functions {@code sign.hmac} and {@code sign.fail}, registered in this module's test resources, as a
 * deployment registers its own: the feature {@code sign 1}.
 */
public final class TestFunctions implements FunctionProvider {

    /**
     * What {@code sign.fail} throws: a message a failure of the step must not show.
     */
    public static final String FAILURE = "a secret the function holds";

    /**
     * How many times {@code sign.hmac} was called, for a test that counts the evaluations of a value.
     */
    public static final AtomicInteger HMAC_CALLS = new AtomicInteger();

    @Override
    public String name() {
        return "sign";
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "Signs a text, as a sample of a deployment's own functions.";
    }

    @Override
    public Map<String, ProvidedFunction> functions() {
        Map<String, ProvidedFunction> functions = new LinkedHashMap<>();
        functions.put("hmac", new ProvidedFunction("The text, signed.",
                List.of(new ProvidedFunction.Argument("text", ArgumentType.TEXT, "the text to sign")), "text",
                arguments -> {
                    HMAC_CALLS.incrementAndGet();
                    return "signed:" + arguments.getFirst();
                }));
        functions.put("fail", new ProvidedFunction("Fails, with a message the step must not show.",
                List.of(new ProvidedFunction.Argument("text", ArgumentType.TEXT, "any text")), "text",
                arguments -> {
                    throw new IllegalStateException(FAILURE);
                }));
        return functions;
    }
}
