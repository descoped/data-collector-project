package io.descoped.dc.core.query;

import io.descoped.dc.api.handler.QueryException;
import io.descoped.dc.api.plan.Diagnostic;

import java.io.Serial;

/**
 * Thrown by {@link QueryCompiler} for a query text that does not compile. Its message names the query's language, shows
 * the query's text, which is the specification's, and the library's problem; {@link #range()} is where in the text the
 * library found the problem, when it says.
 */
public final class QuerySyntaxException extends QueryException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Where in the text the problem is, or {@code null} when the library does not say.
     */
    private final transient Diagnostic.Range range;

    QuerySyntaxException(String language, String text, String problem, Diagnostic.Range range, Throwable cause) {
        super("The " + language + " \"" + text + "\" does not compile: " + problem, cause);
        this.range = range;
    }

    /**
     * The offsets in the query's text of the problem.
     *
     * @return the range, or {@code null} when the library gives no position
     */
    public Diagnostic.Range range() {
        return range;
    }
}
