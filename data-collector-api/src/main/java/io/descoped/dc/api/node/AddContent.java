package io.descoped.dc.api.node;

import java.util.Map;

/**
 * A node that adds the current entry's content to the content stream buffer under a position.
 *
 * @param positionVariableExpression the expression that gives the entry's position
 * @param contentKey                 the key the content is stored under, a template
 * @param state                      the state stored with the content, by key, in the order given: a key with
 *                                   {@code ${...}} in it is evaluated as one expression, a text value with
 *                                   {@code ${...}} in it as a template, and any other key or value is stored as
 *                                   written
 */
public record AddContent(Expression positionVariableExpression, Template contentKey, Map<String, Object> state)
        implements Node {

    /**
     * Creates the node, with an unmodifiable copy of its state, in the order given.
     *
     * @param positionVariableExpression the expression that gives the entry's position
     * @param contentKey                 the key the content is stored under
     * @param state                      the state stored with the content
     */
    public AddContent {
        state = NodeCollections.map(state);
    }

    /**
     * The position's and the content key's texts and the keys of the state, without the state's values: a value may
     * hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "AddContent[positionVariableExpression=" + text(positionVariableExpression) + ", contentKey="
                + text(contentKey) + ", state=" + state.keySet() + "]";
    }

    private static String text(Value value) {
        return value == null ? null : value.text();
    }
}
