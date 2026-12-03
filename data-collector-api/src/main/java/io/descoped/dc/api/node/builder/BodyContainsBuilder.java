package io.descoped.dc.api.node.builder;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.BodyContains;
import io.descoped.dc.api.node.Query;

import java.util.Objects;

/**
 * Builds a {@link BodyContains} predicate, which holds when a query of the response body gives a given string.
 */
@JsonDeserialize(using = NodeBuilderDeserializer.class)
public class BodyContainsBuilder extends ResponsePredicateBuilder {

    @JsonProperty
    QueryBuilder queryBuilder;
    @JsonProperty
    String equalToStringLiteral;

    /**
     * Creates the builder.
     *
     * @param queryBuilder         the query that reads a string from the response body
     * @param equalToStringLiteral the string the query's result must equal
     */
    public BodyContainsBuilder(QueryBuilder queryBuilder, String equalToStringLiteral) {
        super(BuilderType.HttpResponseBodyContains);
        this.queryBuilder = queryBuilder;
        this.equalToStringLiteral = equalToStringLiteral;
    }

    @SuppressWarnings("unchecked") // the caller names the node type it builds
    @Override
    public <R extends Base> R build(BuildContext buildContext) {
        Query query = queryBuilder.build(buildContext);
        return (R) new BodyContains(query, equalToStringLiteral);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        if (!super.equals(o)) return false;
        BodyContainsBuilder that = (BodyContainsBuilder) o;
        return Objects.equals(queryBuilder, that.queryBuilder) &&
                Objects.equals(equalToStringLiteral, that.equalToStringLiteral);
    }

    @Override
    public int hashCode() {
        return Objects.hash(super.hashCode(), queryBuilder, equalToStringLiteral);
    }

    @Override
    public String toString() {
        return "BodyContainsBuilder{" +
                "queryBuilder=" + queryBuilder +
                ", equalToStringLiteral='" + equalToStringLiteral + '\'' +
                '}';
    }

}
