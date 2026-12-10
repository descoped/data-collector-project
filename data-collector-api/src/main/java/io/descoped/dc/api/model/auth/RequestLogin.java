package io.descoped.dc.api.model.auth;

import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Map;

/**
 * A login by requests: the requests that get the values a source asks for, and the headers it gives every
 * {@link Request} that names it by its id. Its requests run in order, each reading the values the requests before it
 * read ({@link LoginRequest#next()}); its headers read them all. It sees the run's variables and no request's. Its own
 * requests go where their URLs say, each with the session of the login it names, if any.
 *
 * @param id       the login's id
 * @param requests the requests, in order; at least one
 * @param headers  the headers it gives, the values by header name, in the order written: a name written twice has
 *                 two values; at least one
 * @param origins  the origins beside the source's that its headers may go to, each a scheme, a host and an optional
 *                 port, which the specification's parameters fill in, in the order written
 */
public record RequestLogin(String id, List<LoginRequest> requests, Map<String, List<Value>> headers,
                           List<Value> origins) implements Login {

    /**
     * Creates the login, with unmodifiable copies of its requests, headers and origins, in the order given.
     *
     * @param id       the login's id
     * @param requests the requests
     * @param headers  the headers
     * @param origins  the further origins of its headers
     * @throws NullPointerException     if a part is {@code null}, or a list holds {@code null}
     * @throws IllegalArgumentException if the id or a header's name is blank, a header has no value, or there is no
     *                                  request or no header
     */
    public RequestLogin {
        ModelCollections.name(id, "id");
        requests = ModelCollections.list(requests, "requests");
        if (requests.isEmpty()) {
            throw new IllegalArgumentException("requests is empty");
        }
        headers = ModelCollections.mapOfLists(headers, "headers");
        if (headers.isEmpty()) {
            throw new IllegalArgumentException("headers is empty");
        }
        origins = ModelCollections.list(origins, "origins");
    }

    /**
     * The id, the names of the headers and how many origins it lists, without a request, a header's value or an
     * origin: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "RequestLogin[id=" + id + ", requests=" + requests.size() + ", headers=" + headers.keySet()
                + ", origins=" + origins.size() + "]";
    }
}
