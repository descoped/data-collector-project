package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>accept codes</code>, optionally with <code>when query is "a", "b"</code>: the answers that are right.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param codes  the status codes, in order
 * @param when   the query on the body, or {@code null}
 * @param values the values the query may give, in order; empty without <code>when</code>
 */
public record Accept(Span span, Trivia trivia, List<Code> codes, Query when, List<StringLiteral> values)
        implements RequestLine {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param codes  the status codes, in order
     * @param when   the query on the body, or {@code null}
     * @param values the values the query may give, in order; empty without <code>when</code>
     */
    public Accept {
        codes = List.copyOf(codes);
        values = List.copyOf(values);
    }
}
