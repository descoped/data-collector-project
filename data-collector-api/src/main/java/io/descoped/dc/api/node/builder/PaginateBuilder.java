package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Condition;
import io.descoped.dc.api.node.Execute;
import io.descoped.dc.api.node.Paginate;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Builds a {@link Paginate} node, which pages through an API: for each page it runs its execute targets with its
 * variables, prefetches the next page when few positions are pending, and stops when its condition holds.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class PaginateBuilder extends NodeWithIdBuilder {

    @JsonProperty
    Map<String, String> variables = new LinkedHashMap<>();
    @JsonProperty("iterate")
    List<ExecuteBuilder> children = new ArrayList<>();
    @JsonProperty
    int threshold;
    @JsonProperty("until")
    ConditionBuilder conditionBuilder;
    @JsonProperty
    boolean addPageContent;
    @JsonProperty
    String positionVariable;

    PaginateBuilder() {
        super(BuilderType.Paginate);
    }

    /**
     * Creates the builder.
     *
     * @param id the paginate's id, by which the specification refers to it as a function
     */
    public PaginateBuilder(String id) {
        super(BuilderType.Paginate);
        setId(id);
    }

    /**
     * Sets a variable given to the targets, replacing an earlier one with the same name. The value applies only
     * when the input does not set the variable; an expression whose variable the input sets is evaluated.
     *
     * @param identifier the variable's name
     * @param expression the variable's value or expression
     * @return this builder
     */
    public PaginateBuilder variable(String identifier, String expression) {
        variables.put(identifier, expression);
        return this;
    }

    /**
     * Adds a target that runs for each page.
     *
     * @param executeBuilder the target's builder
     * @return this builder
     */
    public PaginateBuilder iterate(ExecuteBuilder executeBuilder) {
        children.add(executeBuilder);
        return this;
    }

    /**
     * Sets the prefetch threshold: the next page is fetched when fewer positions than this are pending.
     *
     * @param threshold the threshold
     * @return this builder
     */
    public PaginateBuilder prefetchThreshold(int threshold) {
        this.threshold = threshold;
        return this;
    }

    /**
     * Sets the condition that stops the pagination. It is required: building fails without it.
     *
     * @param conditionBuilder the condition's builder
     * @return this builder
     */
    public PaginateBuilder until(ConditionBuilder conditionBuilder) {
        this.conditionBuilder = conditionBuilder;
        return this;
    }

    /**
     * Makes each page's response body be added as content, under the position in the given variable.
     *
     * @param positionVariable the name of the variable that holds the page's position
     * @return this builder
     */
    public PaginateBuilder addPageContent(String positionVariable) {
        this.positionVariable = positionVariable;
        this.addPageContent = true;
        return this;
    }

    @SuppressWarnings("unchecked")
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        List<Execute> executeNodeList = new ArrayList<>();

        for (ExecuteBuilder executeBuilder : children) {
            Execute executeNode = executeBuilder.build(buildContext);
            executeNodeList.add(executeNode);
        }

        Condition conditionNode = conditionBuilder.build(buildContext);

        return (R) new Paginate(getId(), variables, executeNodeList, threshold, conditionNode, addPageContent, positionVariable);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        PaginateBuilder that = (PaginateBuilder) o;
        return threshold == that.threshold &&
                addPageContent == that.addPageContent &&
                variables.equals(that.variables) &&
                children.equals(that.children) &&
                Objects.equals(conditionBuilder, that.conditionBuilder) &&
                Objects.equals(positionVariable, that.positionVariable);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), variables, children, threshold, conditionBuilder, addPageContent, positionVariable);
    }

    @Override
    public String toString() {
        return "PaginateBuilder{" +
                "variables=" + variables +
                ", children=" + children +
                ", threshold=" + threshold +
                ", conditionBuilder=" + conditionBuilder +
                ", addPageContent=" + addPageContent +
                ", positionVariable='" + positionVariable + '\'' +
                ", id='" + id + '\'' +
                '}';
    }
}
