package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.NextPage;
import io.descoped.dc.api.node.Query;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Builds a {@link NextPage} node, which reads the variables of the next page from a page's response, one query per
 * variable.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class NextPageBuilder extends NodeBuilder {

    @JsonProperty("outputs")
    Map<String, QueryBuilder> outputMap = new LinkedHashMap<>();

    /**
     * Creates the builder without outputs.
     */
    public NextPageBuilder() {
        super(BuilderType.NextPage);
    }

    /**
     * Adds an output variable, replacing an earlier one with the same name.
     *
     * @param variable     the variable's name
     * @param queryBuilder the query that reads the variable's value from the response body
     * @return this builder
     */
    public NextPageBuilder output(String variable, QueryBuilder queryBuilder) {
        outputMap.put(variable, queryBuilder);
        return this;
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        Map<String, Query> queryNodeMap = new LinkedHashMap<>();
        for (Map.Entry<String, QueryBuilder> entry : outputMap.entrySet()) {
            queryNodeMap.put(entry.getKey(), entry.getValue().build(buildContext));
        }
        return (R) new NextPage(queryNodeMap);
    }
}
