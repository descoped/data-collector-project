package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>auth name { request... header... }</code>: a login, its requests in order and the headers it gives the
 * requests that name it.
 *
 * @param span     where it is in the text
 * @param trivia   the comments and blank lines around it
 * @param name     the name of the login
 * @param requests the requests, in order
 * @param headers  the headers it gives, in order
 * @param close    the comments and blank lines before its closing <code>}</code>
 */
public record Auth(Span span, Trivia trivia, Name name, List<AuthRequest> requests, List<HeaderLine> headers,
        Leading close)
        implements Header {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span     where it is in the text
     * @param trivia   the comments and blank lines around it
     * @param name     the name of the login
     * @param requests the requests, in order
     * @param headers  the headers it gives, in order
     * @param close    the comments and blank lines before its closing <code>}</code>
     */
    public Auth {
        requests = List.copyOf(requests);
        headers = List.copyOf(headers);
    }
}
