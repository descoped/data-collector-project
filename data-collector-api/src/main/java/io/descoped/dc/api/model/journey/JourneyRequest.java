package io.descoped.dc.api.model.journey;

import io.descoped.dc.api.model.Login;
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
 * A request of a journey by requests ({@link ByRequests}): sent as a {@link Request} is, perhaps again until its
 * answer says so, and read for the values of the journey. The values of a journey are kept with its state, so none is
 * secret: a {@code next} reads the answer only.
 *
 * @param method  the request's method
 * @param url     the request's URL
 * @param login   the id of the {@link Login} whose session the request sends, or {@code null} for none
 * @param headers the request's own headers, the values by header name, in the order written: a name written twice
 *                has two values
 * @param signer  the signer of the request, in place of the source's, or {@code null} for none of its own
 * @param body    the request's body, or {@code null} for none
 * @param retry   when the request is sent again for its status, or {@code null} for never
 * @param accept  the answers the request accepts, in the order written; none means the status 200 alone
 * @param next    the values read from the answer, in order: each is a value of the journey, which the later requests
 *                and the steps of the journey read
 * @param until   what its answer is waited for, or {@code null} when the first answer is the one
 */
public record JourneyRequest(Method method, Value url, String login, Map<String, List<Value>> headers, Signer signer,
                             RequestBody body, Retry retry, List<Accept> accept, List<Next> next, AnswerWait until) {

    /**
     * Creates the request, with unmodifiable copies of its maps and lists, in the order given.
     *
     * @param method  the method
     * @param url     the URL
     * @param login   the id of the login, or {@code null}
     * @param headers the request's own headers
     * @param signer  the signer of the request, or {@code null}
     * @param body    the body, or {@code null}
     * @param retry   when the request is sent again for its status, or {@code null}
     * @param accept  the answers the request accepts
     * @param next    the values read from the answer
     * @param until   what its answer is waited for, or {@code null}
     * @throws NullPointerException     if a part that is not optional is {@code null}, or a list holds {@code null}
     * @throws IllegalArgumentException if the login or a header's name is blank, or a header has no value
     */
    public JourneyRequest {
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(url, "url");
        ModelCollections.optionalName(login, "login");
        headers = ModelCollections.mapOfLists(headers, "headers");
        accept = ModelCollections.list(accept, "accept");
        next = ModelCollections.list(next, "next");
    }

    /**
     * The request as a {@link Request} of its journey, with no steps: what a run sends.
     *
     * @param journey the id of the journey
     * @return the request
     */
    public Request asRequest(String journey) {
        return new Request(journey, List.of(), method, url, login, signer, null, headers, body, retry, accept,
                List.of());
    }

    /**
     * The method, the login, the signer, the names of the headers and of the values, and its wait, without the URL, a
     * header's value, an argument of the signer or the body: each may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "JourneyRequest[method=" + method + (login == null ? "" : ", login=" + login)
                + (signer == null ? "" : ", signer=" + signer) + ", headers=" + headers.keySet() + ", next="
                + next.stream().map(Next::name).toList() + (until == null ? "" : ", until=" + until) + "]";
    }
}
