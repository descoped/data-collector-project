package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.XPath;

/**
 * Builds an {@link XPath} query, which reads values from an XML document with an XPath expression.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class XPathBuilder extends QueryBuilder {

    @JsonProperty
    String expression;

    /**
     * Creates the builder.
     *
     * @param expression the XPath expression
     */
    public XPathBuilder(String expression) {
        super(BuilderType.QueryXPath);
        this.expression = expression;
    }

    @SuppressWarnings("unchecked")
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        return (R) new XPath(expression);
    }
}
