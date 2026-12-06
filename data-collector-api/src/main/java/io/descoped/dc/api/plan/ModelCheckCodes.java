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
     * A call names a function the specification does not have.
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
     * The next value of a feed has another name than its paging value, which its start names.
     */
    public static final String NEXT_NAME = "check.next-name";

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
     * A call does not give a parameter of the function it calls: a function sees only what it is given.
     */
    public static final String MISSING_ARGUMENT = "check.missing-argument";

    /**
     * A call gives an argument the function it calls does not take.
     */
    public static final String UNKNOWN_ARGUMENT = "check.unknown-argument";

    /**
     * The start function takes parameters, which nothing calls it to give.
     */
    public static final String START_PARAMETERS = "check.start-parameters";

    /**
     * A name that means something else where it stands: {@code key}, the key of an item, as a parameter, a paging value
     * or a variable of an item; or {@code limit}, {@code read-ahead} or {@code debug}, the settings of a task, as a
     * parameter of the specification.
     */
    public static final String RESERVED_NAME = "check.reserved-name";

    /**
     * A parameter of a function, a paging value or a variable of an item has the name of another value the function
     * already sees: a parameter of the specification, a parameter of its function, or its feed's paging value. One
     * name is one value.
     */
    public static final String NAME_TAKEN = "check.name-taken";

    /**
     * A URL that starts with {@code /} in a specification without a {@code source}, which it would be relative to; or
     * a request signed by a signer of its own in a specification without a source, whose origin alone a signer signs
     * for.
     */
    public static final String NO_SOURCE = "check.no-source";

    /**
     * A request whose URL goes, as far as its text says, to an origin its credentials are not for: one that names a
     * login and goes to neither the origin of the source's URL nor an origin the login lists ({@code for}), or one
     * signed by a signer of its own that does not go to the origin of the source's URL.
     */
    public static final String NOT_FOR_HOST = "check.not-for-host";

    /**
     * An origin a login lists ({@code for}) that is not an origin: an {@code http} or {@code https} URL with a host
     * and an optional port, and no path, query or fragment.
     */
    public static final String NOT_AN_ORIGIN = "check.not-an-origin";

    /**
     * The model is larger than the checks follow: more steps along its call paths than {@link ModelChecks#MAX_STEPS},
     * or an address deeper than {@link ModelChecks#MAX_DEPTH}.
     */
    public static final String TOO_LARGE = "check.too-large";

    private ModelCheckCodes() {
    }
}
