package io.descoped.dc.core.handler;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.handler.QueryResult;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.Body;
import io.descoped.dc.api.plan.PlanStep;

import java.nio.charset.StandardCharsets;

/**
 * Executes a {@code Body} query: the result is the whole response body as a UTF-8 string.
 */
public class BodyHandler extends AbstractHandler<Body> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public BodyHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext context) {
        Response response = context.state(Response.class);
        String body = new String(response.body(), StandardCharsets.UTF_8);
        QueryResult<String> queryResult = new QueryResult<>(body);
        return ExecutionContext.empty().state(QueryResult.class, queryResult);
    }
}
