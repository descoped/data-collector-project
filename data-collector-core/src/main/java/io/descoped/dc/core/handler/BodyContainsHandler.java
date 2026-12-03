package io.descoped.dc.core.handler;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.BodyContains;
import io.descoped.dc.api.node.ResponsePredicate;
import io.descoped.dc.api.plan.PlanStep;

/**
 * Executes a {@code BodyContains} predicate: the result is true when the node's query, evaluated as a string literal
 * on the response body, equals the node's string. Without a response it returns an empty context.
 */
public class BodyContainsHandler extends AbstractResponsePredicateHandler<BodyContains> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public BodyContainsHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext context) {
        Response response = context.state(Response.class);
        if (response == null) {
            return ExecutionContext.empty();
        }

        String queryResult = Queries.from(context, step.child("query")).evaluateStringLiteral(response.body());

        Boolean test = node.equalToStringLiteral().equals(queryResult);

        return ExecutionContext.empty().state(ResponsePredicate.RESPONSE_PREDICATE_RESULT, test);
    }

}
