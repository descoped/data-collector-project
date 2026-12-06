package io.descoped.dc.samples.functions;

import io.descoped.dc.api.function.FunctionProvider;
import io.descoped.dc.api.function.ValueFunction;

import java.util.Map;

/**
 * Gives the functions {@code sign.hmac} and {@code sign.fail}, registered in this module's test resources, as a
 * deployment registers its own.
 */
public final class TestFunctions implements FunctionProvider {

    /**
     * What {@code sign.fail} throws: a message a failure of the step must not show.
     */
    public static final String FAILURE = "a secret the function holds";

    @Override
    public String name() {
        return "sign";
    }

    @Override
    public Map<String, ValueFunction> functions() {
        return Map.of(
                "hmac", arguments -> "signed:" + arguments.getFirst(),
                "fail", arguments -> {
                    throw new IllegalStateException(FAILURE);
                });
    }
}
