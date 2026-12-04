package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>identity name jwt { line... }</code>: a signing identity for a JWT grant.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the identity
 * @param lines  the lines, in order
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record Identity(Span span, Trivia trivia, Name name, List<JwtLine> lines, Leading close) implements Header {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param name   the name of the identity
     * @param lines  the lines, in order
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public Identity {
        lines = List.copyOf(lines);
    }
}
