package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>get name url { line... step... }</code>, also with <code>post</code>, <code>put</code> and <code>delete</code>:
 * a function that sends one request and runs its steps on the answer.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param method the method
 * @param name   the name of the function
 * @param url    the URL, or {@code null} after a mistake
 * @param lines  the request lines, in order
 * @param steps  the steps, in order
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record Request(Span span, Trivia trivia, Method method, Name name, Value url, List<RequestLine> lines,
        List<Step> steps, Leading close)
        implements Function {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param method the method
     * @param name   the name of the function
     * @param url    the URL, or {@code null} after a mistake
     * @param lines  the request lines, in order
     * @param steps  the steps, in order
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public Request {
        lines = List.copyOf(lines);
        steps = List.copyOf(steps);
    }
}
