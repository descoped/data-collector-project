package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.api.Method;
import io.descoped.dc.dsl.syntax.AuthStep;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Statement;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;

import java.util.List;

/**
 * <code>get url { line... next... expires... }</code>, also with <code>post</code>, <code>put</code> and
 * <code>delete</code>: a request of a login, which has no name.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param method the method
 * @param url    the URL, or {@code null} after a mistake
 * @param lines  the request lines, in order
 * @param steps  the <code>next</code> and <code>expires</code> lines, in order
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record AuthRequest(Span span, Trivia trivia, Method method, Value url, List<RequestLine> lines,
        List<AuthStep> steps, Leading close)
        implements Statement {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param method the method
     * @param url    the URL, or {@code null} after a mistake
     * @param lines  the request lines, in order
     * @param steps  the <code>next</code> and <code>expires</code> lines, in order
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public AuthRequest {
        lines = List.copyOf(lines);
        steps = List.copyOf(steps);
    }
}
