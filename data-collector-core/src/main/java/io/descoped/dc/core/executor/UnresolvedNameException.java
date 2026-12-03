package io.descoped.dc.core.executor;

import java.io.Serial;
import java.util.Objects;

/**
 * {@link Worker.WorkerBuilder#build()} refuses a specification for a name in it that the worker cannot resolve: a
 * processor or a certificate bundle the worker does not have. The specification compiles, but this worker cannot run
 * it. The code names the kind of name, in the form of a diagnostic's code; the message names the name, never a value.
 */
public class UnresolvedNameException extends IllegalStateException {

    /**
     * A {@code Process} node names a processor that no provider gives and no class is registered for.
     */
    public static final String UNKNOWN_PROCESSOR = "process.unknown-processor";

    /**
     * The specification names a certificate bundle that is not among the bundles the worker has.
     */
    public static final String UNKNOWN_BUNDLE = "security.unknown-bundle";

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * The kind of name that is not resolved.
     */
    private final String code;

    /**
     * Creates the exception.
     *
     * @param code    the kind of name, {@link #UNKNOWN_PROCESSOR} or {@link #UNKNOWN_BUNDLE}
     * @param message the message, which names the name
     */
    public UnresolvedNameException(String code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    /**
     * The kind of name that is not resolved.
     *
     * @return the code
     */
    public String code() {
        return code;
    }
}
