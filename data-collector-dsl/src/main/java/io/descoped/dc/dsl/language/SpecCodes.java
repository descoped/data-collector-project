package io.descoped.dc.dsl.language;

import java.util.List;

/**
 * The codes of conformance: whether a text says which features it uses, and uses only those, in versions a server
 * has. The parser gives those about the text ({@link #MISSING_USES}, {@link #DUPLICATE_FEATURE},
 * {@link #CORE_NAMED}, {@link #NOT_IN_USES}, {@link #LATER_WORD}), and {@link #UNKNOWN_VERSION} for a feature whose
 * words it reads by their tables, a domain; the check of a specification gives those about what a server has
 * ({@link #UNKNOWN_FEATURE}, {@link #UNKNOWN_VERSION}) and {@link #NOT_IN_USES} for a model.
 */
public final class SpecCodes {

    /**
     * A text whose first line in the specification is not its {@code uses} line.
     */
    public static final String MISSING_USES = "spec.missing-uses";

    /**
     * A feature named twice on the {@code uses} line.
     */
    public static final String DUPLICATE_FEATURE = "spec.duplicate-feature";

    /**
     * The core named on the {@code uses} line: every text is the core, which is never named.
     */
    public static final String CORE_NAMED = "spec.core-named";

    /**
     * A word, a query language, a provider of functions, a provider of signers or a fetcher of a feature the
     * {@code uses} line does not name.
     */
    public static final String NOT_IN_USES = "spec.not-in-uses";

    /**
     * A feature the server does not have.
     */
    public static final String UNKNOWN_FEATURE = "spec.unknown-feature";

    /**
     * A version of a feature the server does not read: another major, or a later minor than it has.
     */
    public static final String UNKNOWN_VERSION = "spec.unknown-version";

    /**
     * A word of a later minor version of its feature than the {@code uses} line names: the text is not written for
     * the version it names.
     */
    public static final String LATER_WORD = "spec.later-word";

    /**
     * Every code, in the order above.
     */
    public static final List<String> ALL = List.of(MISSING_USES, DUPLICATE_FEATURE, CORE_NAMED, NOT_IN_USES,
            UNKNOWN_FEATURE, UNKNOWN_VERSION, LATER_WORD);

    private SpecCodes() {
    }
}
