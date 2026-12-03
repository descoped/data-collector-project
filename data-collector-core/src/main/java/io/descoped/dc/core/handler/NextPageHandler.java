package io.descoped.dc.core.handler;

import io.descoped.dc.api.PageContext;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.NextPage;
import io.descoped.dc.api.plan.PlanStep;

/**
 * Executes a {@code NextPage} node: evaluates each output query on the response body, and sets the result both as a
 * variable of the output context and as a next position of the page context.
 */
public class NextPageHandler extends AbstractNodeHandler<NextPage> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public NextPageHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext input) {
        super.execute(input);
        ExecutionContext output = ExecutionContext.empty();

        Response response = input.state(Response.class);
        byte[] body = response.body();

        PageContext.Builder pageContextBuilder = input.state(PageContext.Builder.class);

        for (String variableName : node.outputs().keySet()) {
            String variableValue = Queries.from(input, step.child("outputs", variableName)).evaluateStringLiteral(body);
            output.variables().put(variableName, variableValue);
            pageContextBuilder.addNextPosition(variableName, variableValue);
        }

        return output;
    }
}
