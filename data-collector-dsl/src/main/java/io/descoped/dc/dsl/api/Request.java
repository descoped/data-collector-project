package io.descoped.dc.dsl.api;

import io.descoped.dc.dsl.syntax.Function;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.RequestLine;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;
import io.descoped.dc.dsl.syntax.Value;

import java.util.List;

/**
 * <code>get name(parameter, ...) url { line... step... }</code>, the parameters optional, also with <code>post</code>,
 * <code>put</code> and <code>delete</code>: a function that sends one request and runs its steps on the answer.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param method the method
 * @param name   the name of the function
 * @param parameters the names of its parameters, in order; empty when it takes none
 * @param url    the URL, or {@code null} after a mistake
 * @param lines  the request lines, in order
 * @param steps  the steps, in order
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record Request(Span span, Trivia trivia, Method method, Name name, List<Name> parameters, Value url,
        List<RequestLine> lines, List<Step> steps, Leading close)
        implements Function {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param method the method
     * @param name   the name of the function
     * @param parameters the names of its parameters, in order; empty when it takes none
     * @param url    the URL, or {@code null} after a mistake
     * @param lines  the request lines, in order
     * @param steps  the steps, in order
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public Request {
        parameters = List.copyOf(parameters);
        lines = List.copyOf(lines);
        steps = List.copyOf(steps);
    }
}
