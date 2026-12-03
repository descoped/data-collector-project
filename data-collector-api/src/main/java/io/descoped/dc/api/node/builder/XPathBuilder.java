package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.XPath;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Builds an {@link XPath} query, which reads values from an XML document with an XPath expression; a value of the run
 * reaches the query through a binding ({@link #bind(String, String)}).
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class XPathBuilder extends QueryBuilder {

    @JsonProperty
    String expression;
    @JsonProperty
    final Map<String, String> bindings = new LinkedHashMap<>();

    /**
     * Creates the builder.
     *
     * @param expression the XPath expression
     */
    public XPathBuilder(String expression) {
        super(BuilderType.QueryXPath);
        this.expression = expression;
    }

    /**
     * Binds a variable of the run to the query under the variable's own name: the query reads it as {@code $name}.
     *
     * @param name the name in the query and of the run's variable
     * @return this builder
     */
    public XPathBuilder bind(String name) {
        return bind(name, name);
    }

    /**
     * Binds a variable of the run to the query under a name: the query reads it as {@code $name}. A second binding
     * of a name replaces the first.
     *
     * @param name     the name in the query
     * @param variable the name of the run's variable
     * @return this builder
     */
    public XPathBuilder bind(String name, String variable) {
        bindings.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(variable, "variable"));
        return this;
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        return (R) new XPath(expression, bindings);
    }
}
