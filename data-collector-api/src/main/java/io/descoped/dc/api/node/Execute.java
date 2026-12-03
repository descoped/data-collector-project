package io.descoped.dc.api.node;

import java.util.List;
import java.util.Map;

/**
 * A node that executes another function of the specification, given by its id, with input variables. It holds the id,
 * not the function: the plan expands the call, so the function is the child step of the execute's step.
 *
 * @param executeId      the id of the function to execute
 * @param requiredInputs the names of the variables the function needs as input
 * @param inputVariables the queries that give input variables, by variable name, in the order they were written: the
 *                       order in which they are evaluated
 */
public record Execute(String executeId, List<String> requiredInputs, Map<String, Query> inputVariables)
        implements Node {

    /**
     * Creates the node, with unmodifiable copies of its lists and maps, in the order given.
     *
     * @param executeId      the id of the function to execute
     * @param requiredInputs the names of the variables the function needs as input
     * @param inputVariables the queries that give input variables, by variable name
     */
    public Execute {
        requiredInputs = NodeCollections.list(requiredInputs);
        inputVariables = NodeCollections.map(inputVariables);
    }
}
