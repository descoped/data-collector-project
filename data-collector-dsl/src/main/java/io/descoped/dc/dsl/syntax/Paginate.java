package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>paginate name { line... call }</code>: a function that is the loop over pages.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the function
 * @param lines  the lines before the call, in order
 * @param call   the call of the page, or {@code null} when it is missing
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record Paginate(Span span, Trivia trivia, Name name, List<PaginateLine> lines, Call call, Leading close)
        implements Function {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param name   the name of the function
     * @param lines  the lines before the call, in order
     * @param call   the call of the page, or {@code null} when it is missing
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public Paginate {
        lines = List.copyOf(lines);
    }
}
