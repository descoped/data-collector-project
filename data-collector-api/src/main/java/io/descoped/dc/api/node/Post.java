package io.descoped.dc.api.node;

import java.util.List;
import java.util.Map;

/**
 * An HTTP POST operation.
 *
 * @param id                 the operation's id, by which the specification refers to it as a function
 * @param url                the request URL, a template
 * @param headers            the request headers, the values by header name: a value with {@code ${...}} in it is
 *                           evaluated as a template, any other is sent as written
 * @param bodyPublisher      the request body, or {@code null} if the request has none
 * @param responseValidators the validators of the response
 * @param steps              the steps run on the response
 * @param returnVariables    the names of the variables the operation returns
 */
public record Post(String id, Template url, Map<String, List<String>> headers, BodyPublisher bodyPublisher,
                   List<Validator> responseValidators, List<Node> steps, List<String> returnVariables)
        implements Operation {

    /**
     * Creates the operation, with unmodifiable copies of its lists and maps (and of each header's values), in the
     * order given.
     *
     * @param id                 the operation's id
     * @param url                the request URL
     * @param headers            the request headers
     * @param bodyPublisher      the request body
     * @param responseValidators the validators of the response
     * @param steps              the steps run on the response
     * @param returnVariables    the names of the variables the operation returns
     */
    public Post {
        headers = NodeCollections.mapOfLists(headers);
        responseValidators = NodeCollections.list(responseValidators);
        steps = NodeCollections.list(steps);
        returnVariables = NodeCollections.list(returnVariables);
    }

    /**
     * The kind and the id, without the URL, the headers or the steps: a URL or a header value may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "Post[id=" + id + "]";
    }
}
