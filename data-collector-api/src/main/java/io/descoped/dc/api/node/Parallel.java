package io.descoped.dc.api.node;

import java.util.List;
import java.util.Map;

/**
 * A node that splits the response into a list and runs its steps for each item in parallel, then publishes the
 * positions.
 *
 * @param splitQuery the query that splits the response into a list
 * @param variables  the queries of the variables set for each item, by variable name, in the order given
 * @param steps      the steps run for each item
 */
public record Parallel(Query splitQuery, Map<String, Query> variables, List<Node> steps) implements Node {

    /**
     * Creates the node, with unmodifiable copies of its variables and steps, in the order given.
     *
     * @param splitQuery the query that splits the response into a list
     * @param variables  the queries of the variables set for each item
     * @param steps      the steps run for each item
     */
    public Parallel {
        variables = NodeCollections.map(variables);
        steps = NodeCollections.list(steps);
    }
}
