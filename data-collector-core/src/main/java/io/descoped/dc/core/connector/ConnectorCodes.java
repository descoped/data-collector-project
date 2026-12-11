package io.descoped.dc.core.connector;

import java.util.List;

/**
 * The codes of the diagnostics of dc's checks of a connector's function ({@link ConnectorChecks}), each an error, and
 * of the rules of its run, each a failure of the run ({@link ConnectorRefusedException}): what a walk asks of dc that
 * dc refuses.
 */
public final class ConnectorCodes {

    /**
     * A value of a connector's line that reads a secret, directly or through a parameter: a connector's credentials
     * are its login's, which dc applies.
     */
    public static final String SECRET = "connector.secret";

    /**
     * A value that reads a setting or a call, directly or through a parameter, in a slot the connector does not mark
     * hidden: only a hidden slot keeps such a value secret.
     */
    public static final String HIDDEN_VALUE = "connector.hidden-value";

    /**
     * A problem the connector's own check gives with a code its words do not declare, or a restart of a walk with
     * one: the provider is broken.
     */
    public static final String UNKNOWN_CODE = "connector.unknown-code";

    /**
     * A problem the connector's own check gives at a line that is not one of the block it was given: the provider is
     * broken.
     */
    public static final String UNKNOWN_LINE = "connector.unknown-line";

    /**
     * A line of a connector's block whose word is not one of the block it stands in: a model made other than from a
     * text.
     */
    public static final String UNKNOWN_WORD = "connector.unknown-word";

    /**
     * A field of a line that is no slot of its word: a model made other than from a text.
     */
    public static final String UNKNOWN_SLOT = "connector.unknown-slot";

    /**
     * A line with lines of a block under it, whose word opens none: a model made other than from a text.
     */
    public static final String NO_BLOCK = "connector.no-block";

    /**
     * A slot of the kind {@code login} that names a login the specification does not have.
     */
    public static final String UNKNOWN_LOGIN = "connector.unknown-login";

    /**
     * A login in a slot that is not of the kind {@code login}, or a slot of the kind {@code login} that holds anything
     * but a login: a model made other than from a text.
     */
    public static final String LOGIN_SLOT = "connector.login-slot";

    /**
     * A slot of the kind {@code login} that names a login other than the block's own, which lists no origin with
     * {@code for}: such a login goes only to the origins it lists, never to the source's, whose credential is the
     * block's login.
     */
    public static final String LOGIN_ORIGINS = "connector.login-origins";

    /**
     * A connector's own check that throws or gives no list of problems: the provider is broken.
     */
    public static final String CHECK_FAILED = "connector.check-failed";

    /**
     * A specification with a connector and another function: a connector is the one function of its specification,
     * beside its logins.
     */
    public static final String NOT_ALONE = "connector.not-alone";

    /**
     * A specification with a connector and no source: a connector's requests go to the source's origin.
     */
    public static final String NO_SOURCE = "connector.no-source";

    /**
     * A run: an ask to a URL its login may not go to: with the block's login (or none), a URL that is neither a path
     * after the source's URL nor at the source's origin or one the login lists with {@code for}; with another login of
     * the block, a URL that is not at an origin that login lists.
     */
    public static final String ORIGIN = "connector.origin";

    /**
     * A run: an ask that names a login the connector's block does not name, neither in its {@code auth} line nor in a
     * slot of the kind {@code login}.
     */
    public static final String LOGIN = "connector.login";

    /**
     * A run: an ask with a header that would carry a credential ({@code Authorization}, {@code Proxy-Authorization},
     * {@code Cookie}, one the configuration masks) or one the HTTP client sets itself.
     */
    public static final String HEADER = "connector.header";

    /**
     * A run: a position that is blank or longer than the store's most.
     */
    public static final String POSITION = "connector.position";

    /**
     * A run: a batch of more than {@value ConnectorRefusedException#MOST_IN_BATCH} places: the walk commits too
     * seldom.
     */
    public static final String BATCH = "connector.batch";

    /**
     * A run: a part's key that is not 1 to 200 printable ASCII characters with no space and no {@code @}.
     */
    public static final String PART = "connector.part";

    /**
     * A run: a part's state that is not JSON, or larger than 64 KiB, or the changes of a commit larger than 1 MiB.
     */
    public static final String STATE = "connector.state";

    /**
     * A run: a walk that ended while places it asked for were not done.
     */
    public static final String OPEN_SLOT = "connector.open-slot";

    /**
     * A run: a walk, or a piece of its work, that ended while a group of work it made was not closed; dc closes it,
     * which cancels what it still ran.
     */
    public static final String OPEN_GROUP = "connector.open-group";

    /**
     * A run: a place asked for, a commit or a restart on another thread than the one that runs the walk.
     */
    public static final String THREAD = "connector.thread";

    /**
     * Every code, in the order of this class.
     */
    public static final List<String> ALL = List.of(SECRET, HIDDEN_VALUE, UNKNOWN_CODE, UNKNOWN_LINE,
            UNKNOWN_WORD, UNKNOWN_SLOT, NO_BLOCK, UNKNOWN_LOGIN, LOGIN_SLOT, LOGIN_ORIGINS,
            CHECK_FAILED, NOT_ALONE, NO_SOURCE, ORIGIN,
            LOGIN, HEADER, POSITION, BATCH, PART, STATE, OPEN_SLOT, OPEN_GROUP, THREAD);

    private ConnectorCodes() {
    }
}
