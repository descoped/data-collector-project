package io.descoped.dc.api.node.builder;

import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.WhenVariableIsNull;

/**
 * Builds a {@link WhenVariableIsNull} condition, which holds when a variable is null.
 */
public class WhenVariableIsNullBuilder extends ConditionBuilder {

    String identifier;

    /**
     * Creates the builder without a variable; set it with {@link #identifier(String)}.
     */
    public WhenVariableIsNullBuilder() {
    }

    /**
     * Sets the name of the variable.
     *
     * @param identifier the variable's name
     * @return this builder
     */
    public WhenVariableIsNullBuilder identifier(String identifier) {
        this.identifier = identifier;
        return this;
    }

    @SuppressWarnings("unchecked")
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        return (R) new WhenVariableIsNull(identifier);
    }
}
