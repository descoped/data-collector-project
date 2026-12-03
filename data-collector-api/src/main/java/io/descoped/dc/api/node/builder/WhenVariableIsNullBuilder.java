package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.WhenVariableIsNull;

/**
 * Builds a {@link WhenVariableIsNull} condition, which holds when a variable is null.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class WhenVariableIsNullBuilder extends ConditionBuilder {

    @JsonProperty
    String identifier;

    /**
     * Creates the builder without a variable; set it with {@link #identifier(String)}.
     */
    public WhenVariableIsNullBuilder() {
        super(BuilderType.ConditionWhenVariableIsNull);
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
