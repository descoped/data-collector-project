package io.descoped.dc.core.lower;

/**
 * The codes of the diagnostics of {@link Lowering}: what in a model today's nodes cannot hold. Each names the kind of
 * finding; the diagnostic's address and field say where it is.
 */
public final class LoweringCodes {

    /**
     * A call, or the start of the specification, names a function the specification does not have.
     */
    public static final String UNKNOWN_FUNCTION = "lower.unknown-function";

    /**
     * A signed body names an identity the specification does not have.
     */
    public static final String UNKNOWN_IDENTITY = "lower.unknown-identity";

    /**
     * A store is neither inside items nor in a function that a step inside items calls, so it has no position.
     */
    public static final String STORE_OUTSIDE_ITEMS = "lower.store-outside-items";

    /**
     * A next step is inside items or each, and not directly in its function.
     */
    public static final String NESTED_NEXT = "lower.nested-next";

    /**
     * A query names a language today's nodes do not have: they have {@code jq}, {@code xpath} and {@code regex}.
     */
    public static final String UNKNOWN_LANGUAGE = "lower.unknown-language";

    /**
     * A jq or XPath query has an input: today's nodes read the current document only.
     */
    public static final String INPUT_NOT_TAKEN = "lower.input-not-taken";

    /**
     * A regular expression has no input: today's node reads the result of a query before it.
     */
    public static final String INPUT_MISSING = "lower.input-missing";

    /**
     * A regular expression has bindings: today's node takes none.
     */
    public static final String BINDINGS_NOT_TAKEN = "lower.bindings-not-taken";

    /**
     * A request that sends no body, a get or a delete, has one.
     */
    public static final String BODY_NOT_SENT = "lower.body-not-sent";

    /**
     * A request that is not a get has a retry: only today's get holds one.
     */
    public static final String RETRY_NOT_TAKEN = "lower.retry-not-taken";

    /**
     * A range of status codes an accept holds has no code today's nodes know.
     */
    public static final String UNKNOWN_STATUS = "lower.unknown-status";

    /**
     * A part of a multipart body names a charset the JDK does not have.
     */
    public static final String UNKNOWN_CHARSET = "lower.unknown-charset";

    /**
     * The time between the tries of a retry does not fit a whole number of one time unit.
     */
    public static final String OUT_OF_RANGE = "lower.out-of-range";

    /**
     * A name today's nodes use for something else: a variable of items named {@code position}, which is the key, or a
     * claim of an identity named as one of the identity's fields.
     */
    public static final String RESERVED_NAME = "lower.reserved-name";

    private LoweringCodes() {
    }
}
