package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Eval;
import io.descoped.dc.api.node.Expression;
import io.descoped.dc.api.node.Query;

import java.util.Objects;

/**
 * Builds an {@link Eval} query, which evaluates an expression of the expression language. When it has a query, the
 * query's result is first bound to a variable that the expression can use.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class EvalBuilder extends QueryBuilder {

    @JsonProperty("query")
    QueryBuilder queryBuilder;
    @JsonProperty("bindToVariable")
    String bindToVariable;
    @JsonProperty("expression")
    String elExpression;

    /**
     * Creates the builder of an expression without a query.
     *
     * @param elExpression the expression
     */
    public EvalBuilder(String elExpression) {
        super(BuilderType.QueryEval);
        this.elExpression = elExpression;
    }

    /**
     * Creates the builder of an expression with a query.
     *
     * @param queryBuilder   the query whose result is bound to the variable
     * @param bindToVariable the name of the variable
     * @param elExpression   the expression
     */
    public EvalBuilder(QueryBuilder queryBuilder, String bindToVariable, String elExpression) {
        super(BuilderType.QueryEval);
        this.queryBuilder = queryBuilder;
        this.bindToVariable = bindToVariable;
        this.elExpression = elExpression;
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    <R extends Base> R build(BuildContext buildContext) {
        Query query = queryBuilder != null ? queryBuilder.build(buildContext) : null;
        return (R) new Eval(query, bindToVariable, elExpression == null ? null : new Expression(elExpression));
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        EvalBuilder that = (EvalBuilder) o;
        return queryBuilder.equals(that.queryBuilder) &&
                bindToVariable.equals(that.bindToVariable) &&
                elExpression.equals(that.elExpression);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), queryBuilder, bindToVariable, elExpression);
    }

    @Override
    public String toString() {
        return "EvalBuilder{" +
                "queryBuilder=" + queryBuilder +
                ", bindToVariable='" + bindToVariable + '\'' +
                ", elExpression='" + elExpression + '\'' +
                '}';
    }
}
