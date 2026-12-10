package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A function that sends one request and runs its steps on the response: through {@code http}, dc's own fetcher, or
 * through the fetcher its {@link Fetch} names.
 *
 * @param id         the function's id
 * @param parameters the names of its parameters, in the order written
 * @param method  the request's method
 * @param url     the request's URL
 * @param login   the id of the {@link Login} whose headers the request sends, or {@code null} for none
 * @param signer  the signer of the request, in place of the source's, or {@code null} for none of its own
 * @param fetch   the fetcher the request fetches through, or {@code null} for {@code http}
 * @param headers the request's own headers, the values by header name, in the order written: a name written twice
 *                has two values
 * @param body    the request's body, or {@code null} for none
 * @param retry   when the request is sent again, or {@code null} for never
 * @param accept  the answers the request accepts, in the order written; none means the status 200 alone
 * @param steps   the steps run on the response, in order
 */
public record Request(String id, List<String> parameters, Method method, Value url, String login, Signer signer,
                      Fetch fetch, Map<String, List<Value>> headers, RequestBody body, Retry retry, List<Accept> accept,
                      List<Step> steps) implements Function {

    /**
     * Creates the request, with unmodifiable copies of its maps and lists, in the order given.
     *
     * @param id         the function's id
     * @param parameters the names of its parameters
     * @param method  the method
     * @param url     the URL
     * @param login   the id of the login, or {@code null}
     * @param signer  the signer of the request, or {@code null}
     * @param fetch   the fetcher of the request, or {@code null} for {@code http}
     * @param headers the request's own headers
     * @param body    the body, or {@code null}
     * @param retry   when the request is sent again, or {@code null}
     * @param accept  the answers the request accepts
     * @param steps   the steps
     * @throws NullPointerException     if a part that is not optional is {@code null}, or a list holds {@code null}
     * @throws IllegalArgumentException if the id, a parameter, the login or a header's name is blank, a
     *                                  parameter is named twice, or if a header has no value
     */
    public Request {
        ModelCollections.name(id, "id");
        parameters = ModelCollections.uniqueNames(parameters, "parameters");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(url, "url");
        ModelCollections.optionalName(login, "login");
        headers = ModelCollections.mapOfLists(headers, "headers");
        accept = ModelCollections.list(accept, "accept");
        steps = ModelCollections.list(steps, "steps");
    }

    /**
     * {@code Request}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Request";
    }

    /**
     * The id, the parameters, the method, the login, the signer, the fetcher and the names of the headers, without the
     * URL, a header's value, an argument of the signer, an option of the fetcher or the body: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[id=" + id + ", parameters=" + parameters + ", method=" + method
                + (login == null ? "" : ", login=" + login) + (signer == null ? "" : ", signer=" + signer)
                + (fetch == null ? "" : ", fetch=" + fetch) + ", headers=" + headers.keySet() + "]";
    }
}
