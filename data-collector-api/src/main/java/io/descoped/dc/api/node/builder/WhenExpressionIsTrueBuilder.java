package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Expression;
import io.descoped.dc.api.node.WhenExpressionIsTrue;

/**
 * Builds a {@link WhenExpressionIsTrue} condition, which holds when an expression evaluates to true.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class WhenExpressionIsTrueBuilder extends ConditionBuilder {

    @JsonProperty
    String identifier;

    /**
     * Creates the builder without an expression; set it with {@link #identifier(String)}.
     */
    public WhenExpressionIsTrueBuilder() {
        super(BuilderType.ConditionWhenExpressionIsTrue);
    }

    /**
     * Sets the expression.
     *
     * @param identifier the expression
     * @return this builder
     */
    public WhenExpressionIsTrueBuilder identifier(String identifier) {
        this.identifier = identifier;
        return this;
    }

    @SuppressWarnings("unchecked")
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        return (R) new WhenExpressionIsTrue(identifier == null ? null : new Expression(identifier));
    }
}
