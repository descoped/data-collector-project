package io.descoped.dc.core.http;

import io.descoped.dc.core.document.ResponseRefusedException;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;

/**
 * A subscriber that receives a response body and makes it into a value. A client tells it the answer's headers
 * before the body, and waits for {@link #completion()}.
 *
 * @param <T> the value's type
 */
public interface BodyHandler<T> extends Flow.Subscriber<List<ByteBuffer>> {

    /**
     * Body outcome
     *
     * @return whatever outcome that was processed by the subscriber
     */
    T body();

    /**
     * Told the headers of the answer before its body: a handler that decodes the content coding reads it here. A body
     * given without this is taken as it is.
     *
     * @param headers the headers
     */
    default void onResponse(Headers headers) {
        // a handler that takes the body as it is reads no header
    }

    /**
     * Completes when the handler is done with the body: after it is whole, or as soon as the handler fails, which may
     * be before the source has sent all of it.
     *
     * @return the completion
     */
    CompletionStage<Void> completion();

    /**
     * Why the handler refused the answer.
     *
     * @return the refusal, or empty when it refused none
     */
    default Optional<ResponseRefusedException> refusal() {
        return Optional.empty();
    }

    /**
     * The body of a handler that holds it in memory, which is then the body of the response.
     *
     * @return the body, or empty when the handler puts it elsewhere
     */
    default Optional<byte[]> inMemory() {
        return Optional.empty();
    }

}
