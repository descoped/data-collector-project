package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>auth name from journey</code>, or <code>auth name from journey { for origin ... }</code>: a login whose
 * session is the cookies a journey ends with.
 *
 * @param span    where it is in the text
 * @param trivia  the comments and blank lines around it
 * @param name    the name of the login
 * @param journey the id of the journey, or {@code null} after a mistake
 * @param origins the origins of its block, in order; empty without a block
 * @param close   the comments and blank lines before its closing <code>}</code>, or {@code null} when it has no
 *                block
 */
public record AuthFrom(Span span, Trivia trivia, Name name, Name journey, List<LoginOrigin> origins, Leading close)
        implements Header {

    /**
     * Creates the node; the list is copied.
     *
     * @param span    where it is in the text
     * @param trivia  the comments and blank lines around it
     * @param name    the name of the login
     * @param journey the id of the journey, or {@code null} after a mistake
     * @param origins the origins of its block, in order
     * @param close   the comments and blank lines before its closing <code>}</code>, or {@code null} without a block
     */
    public AuthFrom {
        origins = List.copyOf(origins);
    }
}
