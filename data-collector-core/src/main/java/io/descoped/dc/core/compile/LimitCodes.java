package io.descoped.dc.core.compile;

/**
 * The codes of the limits of dc that a model can go past ({@code ModelLimits}): what the engine cannot run. Each names
 * the kind of finding; the diagnostic's address and field say where it is. The lowering to today's nodes reports the
 * same findings with the same codes.
 */
public final class LimitCodes {

    /**
     * A query names a language dc does not have: it has {@code jq}, {@code xpath} and {@code regex}.
     */
    public static final String UNKNOWN_LANGUAGE = "lower.unknown-language";

    /**
     * A jq or XPath query has an input: it reads the current document only.
     */
    public static final String INPUT_NOT_TAKEN = "lower.input-not-taken";

    /**
     * A regular expression has no input: it reads the result of a query before it.
     */
    public static final String INPUT_MISSING = "lower.input-missing";

    /**
     * A regular expression has bindings: it takes none.
     */
    public static final String BINDINGS_NOT_TAKEN = "lower.bindings-not-taken";

    /**
     * A request that sends no body, a get or a delete, has one.
     */
    public static final String BODY_NOT_SENT = "lower.body-not-sent";

    /**
     * A request that is not a get has a retry: only a get retries.
     */
    public static final String RETRY_NOT_TAKEN = "lower.retry-not-taken";

    /**
     * A range of status codes an accept holds has no code dc knows.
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
     * A name dc uses for something else: a variable of items named {@code position}, which is the key, or a
     * claim of an identity named as one of the identity's fields.
     */
    public static final String RESERVED_NAME = "lower.reserved-name";

    private LimitCodes() {
    }
}
