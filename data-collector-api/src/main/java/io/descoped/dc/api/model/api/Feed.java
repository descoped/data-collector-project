package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A function that pages through a source: it sends a {@code get} to its URL for each page, with its paging value set,
 * and runs its steps on each answer. The first page takes the value of its {@link Start}, or, in a run that resumes,
 * the value where an earlier run of the same feed stopped; each later page the value its {@link Next} read from the
 * page before it. A feed ends when its next value is {@code null}, when a page has no items, or when its {@link Stop}
 * holds. Its {@link Carry} values are read where a pass ends, and the next pass starts from them.
 *
 * @param id         the function's id
 * @param parameters the names of its parameters, in the order written; a run resumes the feed only for the same
 *                   values of them
 * @param url     the URL of a page, which reads the paging value
 * @param login   the id of the {@link Login} whose headers each page sends, or {@code null} for none
 * @param signer  the signer of each page, in place of the source's, or {@code null} for none of its own
 * @param fetch   the fetcher each page and the request of its start fetch through, or {@code null} for {@code http}
 * @param headers the feed's own headers, the values by header name, in the order written: a name written twice has
 *                two values
 * @param retry   when a page is asked for again, or {@code null} for never
 * @param accept  the answers a page accepts, in the order written; none means the status 200 alone
 * @param start   the paging value of the first page
 * @param steps   the steps run on each page, in order
 * @param next    the paging value of the page after a page, read from its answer
 * @param stop    the comparison that ends the feed at a page, or {@code null} for none
 * @param carry   the values a pass ends with and the next pass starts from, in the order written
 * @param restart the statuses with which the source refuses where a pass starts from what an earlier pass left, so
 *                that a new pass starts over, or {@code null} for none
 */
public record Feed(String id, List<String> parameters, Value url, String login, Signer signer, Fetch fetch,
                   Map<String, List<Value>> headers,
                   Retry retry, List<Accept> accept, Start start, List<Step> steps, Next next, Stop stop,
                   List<Carry> carry, Restart restart)
        implements Function {

    /**
     * Creates the feed, with unmodifiable copies of its maps and lists, in the order given.
     *
     * @param id         the function's id
     * @param parameters the names of its parameters
     * @param url     the URL
     * @param login   the id of the login, or {@code null}
     * @param signer  the signer of each page, or {@code null}
     * @param fetch   the fetcher of each page, or {@code null} for {@code http}
     * @param headers the feed's own headers
     * @param retry   when a page is asked for again, or {@code null}
     * @param accept  the answers a page accepts
     * @param start   the paging value of the first page
     * @param steps   the steps
     * @param next    the paging value of the next page
     * @param stop    the comparison that ends the feed, or {@code null}
     * @param carry   the values a pass ends with
     * @param restart the statuses that start a pass over, or {@code null}
     * @throws NullPointerException     if a part that is not optional is {@code null}, or a list holds {@code null}
     * @throws IllegalArgumentException if the id, a parameter, the login or a header's name is blank, a
     *                                  parameter is named twice, or if a header has no value
     */
    public Feed {
        ModelCollections.name(id, "id");
        parameters = ModelCollections.uniqueNames(parameters, "parameters");
        Objects.requireNonNull(url, "url");
        ModelCollections.optionalName(login, "login");
        headers = ModelCollections.mapOfLists(headers, "headers");
        accept = ModelCollections.list(accept, "accept");
        Objects.requireNonNull(start, "start");
        steps = ModelCollections.list(steps, "steps");
        Objects.requireNonNull(next, "next");
        carry = ModelCollections.list(carry, "carry");
    }

    /**
     * {@code Feed}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Feed";
    }

    /**
     * The request of a page: a {@code get} of the feed's URL, with its login, signer, fetcher, headers, retry and
     * accepts, and its steps, under the feed's id.
     *
     * @return the request
     */
    public Request page() {
        return new Request(id, parameters, Method.GET, url, login, signer, fetch, headers, null, retry, accept,
                steps);
    }

    /**
     * The request whose answer gives the paging value of the first page, when a request finds it: a {@code get} of
     * the start's URL, with the feed's login, signer, fetcher, headers, retry and accepts, and no steps, under the
     * feed's id.
     *
     * @return the request, or {@code null} when the start is a value
     */
    public Request startRequest() {
        return start.isRequest() ? new Request(id, parameters, Method.GET, start.url(), login, signer, fetch,
                headers, null, retry, accept, List.of()) : null;
    }

    /**
     * The id, the parameters, the login, the signer, the fetcher, the names of the headers and the name of the paging
     * value, without the URL, a header's value, an argument of the signer or an option of the fetcher: each may hold a
     * secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[id=" + id + ", parameters=" + parameters + (login == null ? "" : ", login=" + login)
                + (signer == null ? "" : ", signer=" + signer) + (fetch == null ? "" : ", fetch=" + fetch)
                + ", headers=" + headers.keySet() + ", paging=" + start.name() + "]";
    }
}
