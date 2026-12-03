package io.descoped.dc.core.handler;

import com.github.mizosoft.methanol.MultipartBodyPublisher;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.node.BodyPart;
import io.descoped.dc.api.node.BodyPublisher;
import io.descoped.dc.api.node.BodyPublisherProducer;
import io.descoped.dc.api.plan.PlanStep;
import io.descoped.dc.core.executor.Executor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.concurrent.Flow;

/**
 * Executes a {@code BodyPublisher} node: builds the request body publisher for its encoding (plain text, URL encoded
 * form data or multipart form data), sets the {@code Content-Type} header on the request builder for the form
 * encodings, and returns the publisher as the {@code BODY_PUBLISHER_RESULT} state.
 */
public class BodyPublisherHandler extends AbstractHandler<BodyPublisher> {

    private static final Logger LOG = LoggerFactory.getLogger(BodyPublisherHandler.class);

    /**
     * Creates the handler of a plan step.
     *
     * @param step the step to execute, whose node is of the handler's type
     */
    public BodyPublisherHandler(PlanStep step) {
        super(step);
    }

    @Override
    public ExecutionContext execute(ExecutionContext context) {
        Request.Builder requestBuilder = context.state(Request.Builder.class);
        if (requestBuilder == null) {
            LOG.error("Unable to resolve Request.Builder!");
            return ExecutionContext.empty();
        }

        Flow.Publisher<ByteBuffer> byteArrayBodyPublisher;

        switch (node.encoding()) {
            case TEXT_PLAIN:
                byteArrayBodyPublisher = bytesPublisherOf(step.child("plainText"), context);
                break;

            case APPLICATION_X_WWW_FORM_URLENCODED:
                requestBuilder.header("Content-Type", node.encoding().getMimeType());
                byteArrayBodyPublisher = bytesPublisherOf(step.child("urlEncodedData"), context);
                break;

            case MULTIPART_FORM_DATA:
                MultipartBodyPublisher multipartBodyPublisher = multipartBodyPublisher();

                requestBuilder.header("Content-Type", node.encoding().getMimeType() + ";boundary=" + multipartBodyPublisher.boundary());
                byteArrayBodyPublisher = multipartBodyPublisher;
                break;

            default:
                throw new UnsupportedOperationException();
        }

        return ExecutionContext.empty().state(BodyPublisher.BODY_PUBLISHER_RESULT, byteArrayBodyPublisher);
    }

    // the bytes the producer's step gives, or none without a producer
    private Flow.Publisher<ByteBuffer> bytesPublisherOf(PlanStep producer, ExecutionContext context) {
        if (producer == null) {
            return HttpRequest.BodyPublishers.ofByteArray(new byte[0]);
        }
        ExecutionContext bodyPublisherOutput = Executor.execute(producer, context);
        byte[] bytes = bodyPublisherOutput.state((Object) BodyPublisherProducer.class);
        return HttpRequest.BodyPublishers.ofByteArray(bytes);
    }

    private MultipartBodyPublisher multipartBodyPublisher() {
        MultipartBodyPublisher.Builder builder = MultipartBodyPublisher.newBuilder();
        for (BodyPart part : node.parts()) {
            if (part.isTextPart()) {
                builder.textPart(part.name(), part.value());

            } else if (part.isFormPart()) {
                Objects.requireNonNull(part.filename());

                if (part.value() instanceof byte[] partBytes) {
                    builder.formPart(part.name(), part.filename(), HttpRequest.BodyPublishers.ofByteArray(partBytes));

                } else if (part.value() instanceof String partString) {
                    builder.formPart(part.name(), part.filename(), HttpRequest.BodyPublishers.ofByteArray(partString.getBytes()));

                } else {
                    throw new UnsupportedOperationException();
                }
            }
        }
        return builder.build();
    }

}
