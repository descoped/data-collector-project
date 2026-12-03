package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.Node;
import io.descoped.dc.api.node.Query;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Builds an {@link Execute} node, which runs another function of the specification, by its id, with input variables
 * read by queries from the current page entry or response.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class ExecuteBuilder extends NodeBuilder {

    @JsonProperty
    String executeId;
    @JsonProperty
    List<String> requiredInputs = new ArrayList<>();
    @JsonProperty
    Map<String, QueryBuilder> inputVariables = new LinkedHashMap<>();

    /**
     * Creates the builder.
     *
     * @param executeId the id of the function to run; building fails if the specification has no such function
     */
    public ExecuteBuilder(String executeId) {
        super(BuilderType.Execute);
        this.executeId = executeId;
    }

    /**
     * Adds a variable that must be set when the function runs; the execution fails without it.
     *
     * @param identifier the variable's name
     * @return this builder
     */
    public ExecuteBuilder requiredInput(String identifier) {
        requiredInputs.add(identifier);
        return this;
    }

    /**
     * Adds an input variable, replacing an earlier one with the same name.
     *
     * @param identifier   the variable's name
     * @param queryBuilder the query that reads the variable's value
     * @return this builder
     */
    public ExecuteBuilder inputVariable(String identifier, QueryBuilder queryBuilder) {
        inputVariables.put(identifier, queryBuilder);
        return this;
    }

    @SuppressWarnings("unchecked")
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        Map<String, QueryBuilder.QueryNode> inputVariableMap = inputVariables.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, e -> (QueryBuilder.QueryNode) e.getValue().build(buildContext), (x, y) -> y, LinkedHashMap::new));

        if (!buildContext.containsBuilder(executeId)) {
            throw new IllegalStateException("Builder" + this.getClass() + " points to an undefined node: " + this.executeId);
        }
        buildContext.executes(executeId);

        return (R) new ExecuteNode(executeId, requiredInputs, inputVariableMap, buildContext.nodeInstanceById());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        ExecuteBuilder that = (ExecuteBuilder) o;
        return executeId.equals(that.executeId) &&
                Objects.equals(requiredInputs, that.requiredInputs) &&
                Objects.equals(inputVariables, that.inputVariables);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), executeId, requiredInputs, inputVariables);
    }

    static class ExecuteNode extends FlowNode implements Execute {

        final String executeId;
        final List<String> requiredInputs;
        final Map<String, QueryBuilder.QueryNode> inputVariables;
        // the specification's functions, which the build fills; read only to traverse into the function (iterator)
        final Map<String, Node> functions;

        ExecuteNode(String executeId, List<String> requiredInputs, Map<String, QueryBuilder.QueryNode> inputVariables, Map<String, Node> functions) {
            this.executeId = executeId;
            this.requiredInputs = requiredInputs;
            this.inputVariables = inputVariables;
            this.functions = functions;
        }

        @Override
        public String executeId() {
            return executeId;
        }

        @Override
        public List<String> requiredInputs() {
            return requiredInputs;
        }

        @Override
        public Map<String, Query> inputVariable() {
            return inputVariables.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (x, y) -> y, LinkedHashMap::new));
        }

        @Override
        public Iterator<? extends Node> iterator() {
            List<Node> nodeList = createNodeList();
            nodeList.add(Objects.requireNonNull(functions.get(executeId), executeId));
            return nodeList.iterator();
        }

        // within one specification, the id names one function, so the function is not compared
        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (o == null || getClass() != o.getClass()) return false;
            ExecuteNode that = (ExecuteNode) o;
            return executeId.equals(that.executeId) &&
                    Objects.equals(requiredInputs, that.requiredInputs) &&
                    Objects.equals(inputVariables, that.inputVariables);
        }

        @Override
        public int hashCode() {
            return Objects.hash(executeId, requiredInputs, inputVariables);
        }
    }
}
