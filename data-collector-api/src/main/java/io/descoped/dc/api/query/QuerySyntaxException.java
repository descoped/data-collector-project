package io.descoped.dc.api.query;

import java.io.Serial;

/**
 * Thrown by {@link QueryLanguage#compile(String)} for a text that is not a query of the language: what is wrong, as the
 * language says it, and where in the text, when the language knows. The engine reports it as the error
 * {@code query.syntax} at the query's place, with the message "The &lt;title&gt; "&lt;text&gt;" does not compile:
 * &lt;problem&gt;".
 */
public class QuerySyntaxException extends QueryException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Where in the text the problem is, or {@code null} when the language does not say.
     */
    private final transient Range range;

    /**
     * Creates the exception.
     *
     * @param problem what is wrong, without the document of any run
     * @param range   the offsets in the query's text of the problem, or {@code null} when the language does not say
     * @param cause   the language's own exception, or {@code null}
     */
    public QuerySyntaxException(String problem, Range range, Throwable cause) {
        super(problem, cause);
        this.range = range;
    }

    /**
     * What is wrong.
     *
     * @return the problem
     */
    public String problem() {
        return getMessage();
    }

    /**
     * The offsets in the query's text of the problem.
     *
     * @return the range, or {@code null} when the language gives no position
     */
    public Range range() {
        return range;
    }

    /**
     * Where in the text of a query its problem is: the offset of the first character and of the character after the
     * last, from {@code 0}.
     *
     * @param start the offset where the problem starts
     * @param end   the offset after where it ends; {@code start} when it is at one place
     */
    public record Range(int start, int end) {
    }
}
