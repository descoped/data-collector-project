package io.descoped.dc.api.node;

import java.util.List;

/**
 * A node that splits the response into a list and runs its steps for each item.
 *
 * @param splitToListQuery the query that splits the response into a list
 * @param steps            the steps run for each item
 */
public record ForEach(Query splitToListQuery, List<Node> steps) implements Node {

    /**
     * Creates the node, with an unmodifiable copy of its steps, in the order given.
     *
     * @param splitToListQuery the query that splits the response into a list
     * @param steps            the steps run for each item
     */
    public ForEach {
        steps = NodeCollections.list(steps);
    }
}
