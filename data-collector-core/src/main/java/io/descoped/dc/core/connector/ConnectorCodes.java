package io.descoped.dc.core.connector;

import java.util.List;

/**
 * The codes of the diagnostics of dc's checks of a connector's block ({@link ConnectorChecks}), each an error.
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
     * A problem the connector's own check gives with a code its words do not declare: the provider is broken.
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
     * A connector's own check that throws or gives no list of problems: the provider is broken.
     */
    public static final String CHECK_FAILED = "connector.check-failed";

    /**
     * A connector, which dc does not run yet.
     */
    public static final String NOT_BUILT = "connector.not-built";

    /**
     * Every code, in the order of this class.
     */
    public static final List<String> ALL = List.of(SECRET, HIDDEN_VALUE, UNKNOWN_CODE, UNKNOWN_LINE,
            UNKNOWN_WORD, UNKNOWN_SLOT, NO_BLOCK, CHECK_FAILED, NOT_BUILT);

    private ConnectorCodes() {
    }
}
