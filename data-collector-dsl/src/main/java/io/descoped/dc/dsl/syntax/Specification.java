package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>specification name "name" { header... function... }</code>.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param id        the id of the specification
 * @param name      the name of the specification, or {@code null} after a mistake
 * @param headers   the headers, in order
 * @param functions the functions, in order
 * @param close     the comments and blank lines before its closing <code>}</code>
 */
public record Specification(Span span, Trivia trivia, Name id, StringLiteral name, List<Header> headers,
        List<Function> functions, Leading close)
        implements Statement {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span      where it is in the text
     * @param trivia    the comments and blank lines around it
     * @param id        the id of the specification
     * @param name      the name of the specification, or {@code null} after a mistake
     * @param headers   the headers, in order
     * @param functions the functions, in order
     * @param close     the comments and blank lines before its closing <code>}</code>
     */
    public Specification {
        headers = List.copyOf(headers);
        functions = List.copyOf(functions);
    }
}
