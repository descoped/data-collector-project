package io.descoped.dc.api.node;

import io.descoped.dc.api.http.HttpStatus;

import java.util.List;
import java.util.Map;

/**
 * A validator of the response's status code.
 *
 * @param success the status codes that are a success, each with the response predicates that must hold as well
 * @param failed  the status codes that are a failure
 */
public record HttpStatusValidation(Map<HttpStatus, List<ResponsePredicate>> success,
                                   List<HttpStatus> failed) implements Validator {

    /**
     * Creates the validator, with unmodifiable copies of the status codes, in the order given.
     *
     * @param success the status codes that are a success, each with its response predicates
     * @param failed  the status codes that are a failure
     */
    public HttpStatusValidation {
        success = NodeCollections.mapOfLists(success);
        failed = NodeCollections.list(failed);
    }
}
