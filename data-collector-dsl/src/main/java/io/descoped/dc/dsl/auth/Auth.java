package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.api.HeaderLine;
import io.descoped.dc.dsl.syntax.Header;
import io.descoped.dc.dsl.syntax.Leading;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.Trivia;

import java.util.List;

/**
 * <code>auth name { request... header... for... }</code>: a login, its requests in order, the headers it gives the
 * requests that name it, and the origins beside the source's that those headers may go to.
 *
 * @param span     where it is in the text
 * @param trivia   the comments and blank lines around it
 * @param name     the name of the login
 * @param requests the requests, in order
 * @param headers  the headers it gives, in order
 * @param origins  the origins it lists, in order
 * @param close    the comments and blank lines before its closing <code>}</code>
 */
public record Auth(Span span, Trivia trivia, Name name, List<AuthRequest> requests, List<HeaderLine> headers,
        List<LoginOrigin> origins, Leading close)
        implements Header {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span     where it is in the text
     * @param trivia   the comments and blank lines around it
     * @param name     the name of the login
     * @param requests the requests, in order
     * @param headers  the headers it gives, in order
     * @param origins  the origins it lists, in order
     * @param close    the comments and blank lines before its closing <code>}</code>
     */
    public Auth {
        requests = List.copyOf(requests);
        headers = List.copyOf(headers);
        origins = List.copyOf(origins);
    }
}
