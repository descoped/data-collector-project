package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Expression;
import io.descoped.dc.api.node.Publish;

/**
 * Builds a {@link Publish} node, which publishes the content added for the positions to the content stream.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class PublishBuilder extends NodeBuilder {

    @JsonProperty
    String positionVariableExpression;

    /**
     * Creates the builder.
     *
     * @param positionVariableExpression the expression that gives the position to publish
     */
    public PublishBuilder(String positionVariableExpression) {
        super(BuilderType.Publish);
        this.positionVariableExpression = positionVariableExpression;
    }

    @SuppressWarnings("unchecked")
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        return (R) new Publish(positionVariableExpression == null ? null : new Expression(positionVariableExpression));
    }
}
