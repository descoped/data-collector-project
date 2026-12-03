package io.descoped.dc.api.node;

import java.util.Map;

/**
 * A node that gives the variables of the next page.
 *
 * @param outputs the queries that give the next page's variables, by variable name, in the order given
 */
public record NextPage(Map<String, Query> outputs) implements Node {

    /**
     * Creates the node, with an unmodifiable copy of its outputs, in the order given.
     *
     * @param outputs the queries by variable name
     */
    public NextPage {
        outputs = NodeCollections.map(outputs);
    }
}
