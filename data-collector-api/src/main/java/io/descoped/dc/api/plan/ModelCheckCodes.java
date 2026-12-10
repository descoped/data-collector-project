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
     * A request, or a request of a login, names a login the specification does not have.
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
     * A carried value of a feed names neither its paging value nor a parameter of the specification, or a feed carries
     * one name twice.
     */
    public static final String CARRY_NAME = "check.carry-name";

    /**
     * A carried value of a feed names a parameter of the specification whose name is secret, or whose default reads a
     * secret, a setting or a call: a carried value is stored.
     */
    public static final String CARRY_SECRET = "check.carry-secret";

    /**
     * A carried time whose pattern Java cannot read, or whose text varies in width, so that its values would not
     * compare as text.
     */
    public static final String CARRY_PATTERN = "check.carry-pattern";

    /**
     * A carried time whose zone Java does not know.
     */
    public static final String CARRY_ZONE = "check.carry-zone";

    /**
     * A feed's {@code restart when status} names no status, a status twice, a status that is not a 4xx or a 5xx, or one
     * that dc answers itself: 401 (the login runs again), 429 and 503 (the host limiter waits).
     */
    public static final String RESTART_STATUS = "check.restart-status";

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
     * A {@code start with n at once} above the {@code at most n at once} of the same block: the limiter never passes
     * the cap, so it cannot start above it.
     */
    public static final String LIMITS_START_ABOVE_CAP = "limits.start-above-cap";

    /**
     * The origin of a {@code limits for} block, written in full, that is not an origin: an {@code http} or
     * {@code https} URL with a host and an optional port, and no path, query or fragment.
     */
    public static final String LIMITS_NOT_AN_ORIGIN = "limits.not-an-origin";

    /**
     * A {@code limits for} block whose origin has the host of the source's URL, whose limits are the source's own
     * {@code limits} block.
     */
    public static final String LIMITS_OWN_HOST = "limits.own-host";

    /**
     * Two {@code limits for} blocks for one host: the limiter is one per host, and a host has one block of limits.
     */
    public static final String LIMITS_DUPLICATE_HOST = "limits.duplicate-host";

    /**
     * One status both in {@code busy when status} and in {@code blocked when status} of a block.
     */
    public static final String LIMITS_BUSY_AND_BLOCKED = "limits.busy-and-blocked";

    /**
     * A status 2xx or 3xx in {@code busy when status} or {@code blocked when status}: an answer of a source that
     * succeeded, or sends dc on, is never its word that it is busy or that it blocked dc.
     */
    public static final String LIMITS_SUCCESS_STATUS = "limits.success-status";

    /**
     * 429 or 503 in {@code busy when status}: dc reads both as busy already.
     */
    public static final String LIMITS_BUILT_IN_BUSY = "limits.built-in-busy";

    /**
     * 401, 404 or 410 in {@code busy when status} or {@code blocked when status}: dc reads them itself, and a text
     * cannot claim them. A 401 is a login's to decide (it renews the login, or is a refusal after the renewal), and a
     * 404 or a 410 is an answer: what is asked for is not there.
     */
    public static final String LIMITS_RESERVED_STATUS = "limits.reserved-status";

    /**
     * The window of a {@code budget} under 1m, over 24h or not whole minutes, or a fixed one whose length does not
     * divide a day, so its windows could not start at multiples of it from midnight UTC.
     */
    public static final String LIMITS_BUDGET_WINDOW = "limits.budget-window";

    /**
     * Two budgets of one window in one block of limits: a window has one budget.
     */
    public static final String LIMITS_DUPLICATE_BUDGET = "limits.duplicate-budget";

    /**
     * A {@code cost} line in a block of limits without a budget: it would do nothing.
     */
    public static final String LIMITS_COST_WITHOUT_BUDGET = "limits.cost-without-budget";

    /**
     * A {@code cost} above the smallest budget of its block: such a request could never start.
     */
    public static final String LIMITS_COST_ABOVE_BUDGET = "limits.cost-above-budget";

    /**
     * The path of a {@code cost} line that is not a path: not led by {@code /}, with a {@code ?} or a {@code #}, or a
     * {@code **} not at its end.
     */
    public static final String LIMITS_COST_PATH = "limits.cost-path";

    /**
     * A budget or a cost that reads a header that carries credentials ({@code Authorization},
     * {@code Proxy-Authorization}, {@code Cookie}, {@code Set-Cookie}, {@code WWW-Authenticate} or
     * {@code Proxy-Authenticate}) for a number of units.
     */
    public static final String LIMITS_SECRET_HEADER = "limits.secret-header";

    /**
     * The model is larger than the checks follow: more steps along its call paths than {@link ModelChecks#MAX_STEPS},
     * or an address deeper than {@link ModelChecks#MAX_DEPTH}.
     */
    public static final String TOO_LARGE = "check.too-large";

    private ModelCheckCodes() {
    }
}
