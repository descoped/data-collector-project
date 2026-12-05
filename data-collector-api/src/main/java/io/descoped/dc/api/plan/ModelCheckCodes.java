package io.descoped.dc.api.plan;

/**
 * The codes of the diagnostics of {@link ModelChecks}: whether the records of a model of a specification fit
 * together. Each names the kind of finding; the diagnostic's address and field say where it is.
 */
public final class ModelCheckCodes {

    /**
     * The start of the specification is not one of its functions.
     */
    public static final String NO_START_FUNCTION = "check.no-start-function";

    /**
     * A call, a step or the page of a paginate, names a function the specification does not have.
     */
    public static final String UNKNOWN_FUNCTION = "check.unknown-function";

    /**
     * Functions call each other in a cycle.
     */
    public static final String CYCLE = "check.cycle";

    /**
     * A signed body names an identity the specification does not have.
     */
    public static final String UNKNOWN_IDENTITY = "check.unknown-identity";

    /**
     * A request names a login the specification does not have.
     */
    public static final String UNKNOWN_AUTH = "check.unknown-auth";

    /**
     * A function has more than one items step directly in it.
     */
    public static final String MORE_THAN_ONE_ITEMS = "check.more-than-one-items";

    /**
     * An items step is inside another items step or inside an each step, directly or through calls.
     */
    public static final String NESTED_ITEMS = "check.nested-items";

    /**
     * A next step is inside an items step or an each step, and not directly in its function.
     */
    public static final String NESTED_NEXT = "check.nested-next";

    /**
     * A call path from the start function reaches a store step without passing through an items step.
     */
    public static final String STORE_OUTSIDE_ITEMS = "check.store-outside-items";

    /**
     * A json-items or xml-items query is somewhere else than as the split of an items step directly in a request.
     */
    public static final String MISPLACED_STREAM_ITEMS = "check.misplaced-stream-items";

    /**
     * No call path from the start function reaches a function, so it never runs.
     */
    public static final String UNREACHABLE_FUNCTION = "check.unreachable-function";

    /**
     * Two headers of one request, of a login, or of the specification, have names that differ only in upper and lower
     * case.
     */
    public static final String HEADER_CASE = "check.header-case";

    /**
     * A header of a request, of a login, or of the specification, has a name that is not a token of HTTP, so no request
     * can be sent with it.
     */
    public static final String HEADER_NAME = "check.header-name";

    /**
     * The model is larger than the checks follow: more steps along its call paths than {@link ModelChecks#MAX_STEPS},
     * or an address deeper than {@link ModelChecks#MAX_DEPTH}.
     */
    public static final String TOO_LARGE = "check.too-large";

    private ModelCheckCodes() {
    }
}
