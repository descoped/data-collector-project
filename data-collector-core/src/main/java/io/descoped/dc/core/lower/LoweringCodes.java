package io.descoped.dc.core.lower;

import io.descoped.dc.core.compile.LimitCodes;

/**
 * The codes of the diagnostics of {@link Lowering}: what in a model today's nodes cannot hold. Each names the kind of
 * finding; the diagnostic's address and field say where it is.
 */
public final class LoweringCodes {

    /**
     * A query names a language today's nodes do not have: they have {@code jq}, {@code xpath} and {@code regex}.
     */
    public static final String UNKNOWN_LANGUAGE = LimitCodes.UNKNOWN_LANGUAGE;

    /**
     * A jq or XPath query has an input: today's nodes read the current document only.
     */
    public static final String INPUT_NOT_TAKEN = LimitCodes.INPUT_NOT_TAKEN;

    /**
     * A regular expression has no input: today's node reads the result of a query before it.
     */
    public static final String INPUT_MISSING = LimitCodes.INPUT_MISSING;

    /**
     * A regular expression has bindings: today's node takes none.
     */
    public static final String BINDINGS_NOT_TAKEN = LimitCodes.BINDINGS_NOT_TAKEN;

    /**
     * A request that sends no body, a get or a delete, has one.
     */
    public static final String BODY_NOT_SENT = LimitCodes.BODY_NOT_SENT;

    /**
     * A request that is not a get has a retry: only today's get holds one.
     */
    public static final String RETRY_NOT_TAKEN = LimitCodes.RETRY_NOT_TAKEN;

    /**
     * A range of status codes an accept holds has no code today's nodes know.
     */
    public static final String UNKNOWN_STATUS = LimitCodes.UNKNOWN_STATUS;

    /**
     * A part of a multipart body names a charset the JDK does not have.
     */
    public static final String UNKNOWN_CHARSET = LimitCodes.UNKNOWN_CHARSET;

    /**
     * The time between the tries of a retry does not fit a whole number of one time unit.
     */
    public static final String OUT_OF_RANGE = LimitCodes.OUT_OF_RANGE;

    /**
     * A name today's nodes use for something else: a variable of items named {@code position}, which is the key, or a
     * claim of an identity named as one of the identity's fields.
     */
    public static final String RESERVED_NAME = LimitCodes.RESERVED_NAME;

    private LoweringCodes() {
    }
}
