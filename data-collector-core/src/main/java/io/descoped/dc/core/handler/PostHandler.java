package io.descoped.dc.core.handler;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.http.Response;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.Post;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.executor.Executor;

import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.util.concurrent.Flow;

/**
 * Executes a {@code Post} node: sends an HTTP POST request with the body of the node's body publisher, or no body
 * without one, and handles its response.
 */
@SuppressWarnings("unchecked")
public class PostHandler extends OperationHandler<Post> {

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public PostHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext input) {
        super.execute(input);

        int requestTimeout = beforeRequest(input);

        Request.Builder requestBuilder = Request.newRequestBuilder();

        Flow.Publisher<ByteBuffer> byteBufferPublisher;
        if (node.bodyPublisher() != null) {
            ExecutionContext context = ExecutionContext.of(input).state(Request.Builder.class, requestBuilder);
            ExecutionContext output = Executor.execute(step.child("bodyPublisher"), context);
            byteBufferPublisher = output.state(BodyPublisher.BODY_PUBLISHER_RESULT);
        } else {
            byteBufferPublisher = HttpRequest.BodyPublishers.noBody();
        }

        requestBuilder.POST(byteBufferPublisher);

        Response response = doRequest(input, requestTimeout, requestBuilder);

        return handleResponse(input, response);
    }

}
