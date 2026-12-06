package io.descoped.dc.core.compile;

/**
 * The code of a call of a function that the check of a specification refuses.
 */
public final class FunctionCodes {

    /**
     * A call of a function, as a value or in a text (<code>${provider.function(...)}</code>), names a function its
     * provider does not give. A provider the specification does not name on its uses line, or dc does not have, is a
     * finding of conformance ({@code spec.*}).
     */
    public static final String UNKNOWN = "function.unknown";

    /**
     * A call that gives another number of arguments than the function takes, as its provider says.
     */
    public static final String ARGUMENTS = "function.arguments";

    private FunctionCodes() {
    }
}
