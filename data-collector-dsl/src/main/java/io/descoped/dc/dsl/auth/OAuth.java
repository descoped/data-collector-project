package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>auth name oauth { ... }</code>: a standard OAuth 2.0 login, with its lines.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the login
 * @param lines  the lines, in order
 * @param close  the comments and blank lines before its closing <code>}</code>
 */
public record OAuth(Span span, Trivia trivia, Name name, List<OAuthLine> lines, Leading close) implements Header {

    /**
     * Creates the node; the list is copied.
     *
     * @param span   where it is in the text
     * @param trivia the comments and blank lines around it
     * @param name   the name of the login
     * @param lines  the lines, in order
     * @param close  the comments and blank lines before its closing <code>}</code>
     */
    public OAuth {
        lines = List.copyOf(lines);
    }
}
