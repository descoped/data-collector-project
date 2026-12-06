package io.descoped.dc.core.compile;

/**
 * The code of a call of a function that the check of a specification refuses.
 */
public final class FunctionCodes {

    /**
     * A call of a function, as a value or in a text (<code>${provider.function(...)}</code>), names a provider of
     * functions dc does not have, or a function its provider does not give.
     */
    public static final String UNKNOWN = "function.unknown";

    private FunctionCodes() {
    }
}
