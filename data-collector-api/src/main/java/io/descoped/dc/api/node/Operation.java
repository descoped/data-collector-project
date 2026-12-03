package io.descoped.dc.api.node;

import java.util.List;
import java.util.Map;

// common interface for http operations
/**
 * An HTTP operation: a request, the validation of its response and the steps run on the response.
 */
public sealed interface Operation extends NodeWithId permits Get, Post, Put, Delete {

    /**
     * The request URL, a template: each {@code ${...}} in it is replaced by its value.
     *
     * @return the URL, or {@code null} if none is set
     */
    Template url();

    /**
     * The request headers, the values by header name, in the order given. A value with {@code ${...}} in it is
     * evaluated as a template; any other value is sent as written.
     *
     * @return the headers, unmodifiable
     */
    Map<String, List<String>> headers();

    /**
     * The validators of the response.
     *
     * @return the validators
     */
    List<Validator> responseValidators();

    /**
     * The steps run on the response.
     *
     * @return the steps
     */
    List<Node> steps();

    /**
     * The names of the variables the operation returns.
     *
     * @return the names
     */
    List<String> returnVariables();
}
