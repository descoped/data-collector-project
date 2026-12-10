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
 * <code>feed name(parameter, ...) url { line... start step... next stop }</code>, the parameters optional: a function
 * that pages through a source, one request for each page, and runs its steps on each answer.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the function
 * @param parameters the names of its parameters, in order; empty when it takes none
 * @param url    the URL of a page, or {@code null} after a mistake
 * @param lines  the request lines, in order
 * @param paging the <code>start</code>, <code>next</code> and <code>stop</code> lines, in the order written
 * @param steps  the steps, in order
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record Feed(Span span, Trivia trivia, Name name, List<Name> parameters, Value url, List<RequestLine> lines,
        List<FeedLine> paging, List<Step> steps, Leading close)
        implements Function {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param name   the name of the function
     * @param parameters the names of its parameters, in order; empty when it takes none
     * @param url    the URL of a page, or {@code null} after a mistake
     * @param lines  the request lines, in order
     * @param paging the <code>start</code>, <code>next</code> and <code>stop</code> lines, in the order written
     * @param steps  the steps, in order
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public Feed {
        parameters = List.copyOf(parameters);
        lines = List.copyOf(lines);
        paging = List.copyOf(paging);
        steps = List.copyOf(steps);
    }
}
