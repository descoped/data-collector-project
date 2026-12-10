package io.descoped.dc.api.model.auth;

import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Signer;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A request of a {@link RequestLogin}: sent as a {@link Request} is, and read for the values of the login.
 *
 * @param method  the request's method
 * @param url     the request's URL
 * @param login   the id of the {@link Login} whose session the request sends, or {@code null} for none: a login may
 *                use another, never itself or one that uses it
 * @param headers the request's own headers, the values by header name, in the order written: a name written twice
 *                has two values
 * @param signer  the signer of the request, in place of the source's, or {@code null} for none of its own
 * @param body    the request's body, or {@code null} for none
 * @param retry   when the request is sent again, or {@code null} for never
 * @param accept  the answers the request accepts, in the order written; none means the status 200 alone
 * @param next    the values read from the answer, in order: each is a value of the login, which the later requests
 *                of the login and its headers read
 * @param expires the query that reads from the answer in how many seconds the values of the login expire, counted
 *                from the start of the login, or {@code null} when this request does not say
 */
public record LoginRequest(Method method, Value url, String login, Map<String, List<Value>> headers, Signer signer,
                           RequestBody body, Retry retry, List<Accept> accept, List<Next> next, Query expires) {

    /**
     * Creates the request, with unmodifiable copies of its maps and lists, in the order given.
     *
     * @param method  the method
     * @param url     the URL
     * @param login   the id of the login, or {@code null}
     * @param headers the request's own headers
     * @param signer  the signer of the request, or {@code null}
     * @param body    the body, or {@code null}
     * @param retry   when the request is sent again, or {@code null}
     * @param accept  the answers the request accepts
     * @param next    the values read from the answer
     * @param expires the query of the seconds the values live, or {@code null}
     * @throws NullPointerException     if a part that is not optional is {@code null}, or a list holds {@code null}
     * @throws IllegalArgumentException if the login or a header's name is blank, or a header has no
     *                                  value
     */
    public LoginRequest {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(url, "url");
        ModelCollections.optionalName(login, "login");
        headers = ModelCollections.mapOfLists(headers, "headers");
        accept = ModelCollections.list(accept, "accept");
        next = ModelCollections.list(next, "next");
    }

    /**
     * The method, the login, the signer and the names of the headers and of the values, without the URL, a header's
     * value, an argument of the signer or the body: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "LoginRequest[method=" + method + (login == null ? "" : ", login=" + login)
                + (signer == null ? "" : ", signer=" + signer) + ", headers=" + headers.keySet() + ", next="
                + next.stream().map(Next::name).toList() + "]";
    }
}
