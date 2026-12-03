package io.descoped.dc.samples.ske.freg;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.Builders;
import io.descoped.dc.core.handler.Queries;

import io.descoped.dc.test.plan.PlanSteps;
import java.util.List;

public class JqHelper {

    @SuppressWarnings("unchecked") // evaluateList returns the nodes of a JSON document
    public static List<JsonNode> queryList(Object data, String expression) {
        return (List<JsonNode>) Queries.from(PlanSteps.of(Builders.jqpath(expression).build())).evaluateList(data);
    }

    public static Object queryObject(Object data, String expression) {
        return Queries.from(PlanSteps.of(Builders.jqpath(expression).build())).evaluateObject(data);
    }

    public static String queryStringLiteral(Object data, String expression) {
        return Queries.from(PlanSteps.of(Builders.jqpath(expression).build())).evaluateStringLiteral(data);
    }

}
