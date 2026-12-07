package io.descoped.dc.core.document;

import com.github.mizosoft.methanol.BodyDecoder;
import io.descoped.dc.core.http.BodyHandler;
import io.descoped.dc.core.http.Headers;

import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.atomic.AtomicReference;

/**
 * What the body handlers of dc do with a body: they decode its content coding ({@code gzip} or {@code deflate}) as it
 * arrives, and count the decoded bytes against the most dc reads. A body over the most, or with another coding, is
 * refused ({@link ResponseRefusedException}): the subscription is cancelled, and the answer fails at once. An empty
 * body is empty whatever its coding. A handler receives the body of one request.
 *
 * @param <T> what the handler makes of the body
 */
public abstract class DecodingBodyHandler<T> implements BodyHandler<T> {

    /**
     * The codings dc asks for, as its {@code Accept-Encoding}.
     */
    public static final String ACCEPT_ENCODING = "gzip, deflate";

    private static final String CONTENT_ENCODING = "content-encoding";
    // the decoder is given pieces of this size, so what one piece decodes to stays small, even for a bomb
    private static final int PIECE = 8 * 1024;

    // the monitor of the handler's state
    final Object lock = new Object();
    private final long maxBytes;
    private final String bound;
    private final AtomicReference<Flow.Subscription> subscription = new AtomicReference<>();
    private final CompletableFuture<Void> completion = new CompletableFuture<>();
    private volatile List<String> codings = List.of();
    private volatile ResponseRefusedException refusal;
    private volatile boolean stopped;
    private HttpResponse.BodySubscriber<Void> decoder;
    private long size;

    DecodingBodyHandler(long maxBytes, String bound) {
        this.maxBytes = maxBytes;
        this.bound = bound;
    }

    // the most decoded bytes the handler reads
    final long maxBytes() {
        return maxBytes;
    }

    // what sets the most
    final String bound() {
        return bound;
    }

    @Override
    public void onResponse(Headers headers) {
        codings = headers.asMap().entrySet().stream()
                .filter(header -> CONTENT_ENCODING.equalsIgnoreCase(header.getKey()))
                .flatMap(header -> header.getValue().stream())
                .flatMap(value -> Arrays.stream(value.split(",")))
                .map(coding -> coding.strip().toLowerCase(Locale.ROOT))
                .filter(coding -> !coding.isEmpty() && !coding.equals("identity"))
                .map(coding -> coding.equals("x-gzip") ? "gzip" : coding)
                .toList();
    }

    @Override
    public void onSubscribe(Flow.Subscription subscribed) {
        if (stopped || !subscription.compareAndSet(null, subscribed)) {
            subscribed.cancel();
            return;
        }
        // We can handle whatever you've got
        subscribed.request(Long.MAX_VALUE);
    }

    @Override
    public void onNext(List<ByteBuffer> buffers) {
        synchronized (lock) {
            try {
                for (ByteBuffer buffer : buffers) {
                    if (codings.isEmpty()) {
                        take(buffer);
                    } else {
                        decode(buffer);
                    }
                }
            } catch (RuntimeException e) {
                fail(e);
            }
        }
    }

    private void decode(ByteBuffer buffer) {
        while (buffer.hasRemaining() && !isDone()) {
            if (decoder == null) {
                decoder = decoder();
                if (decoder == null) {
                    return;
                }
            }
            int length = Math.min(buffer.remaining(), PIECE);
            ByteBuffer piece = buffer.slice(buffer.position(), length);
            buffer.position(buffer.position() + length);
            decoder.onNext(List.of(piece));
        }
    }

    // the decoder of the one coding of the answer, made at its first byte; null, and the answer refused, for another
    private HttpResponse.BodySubscriber<Void> decoder() {
        Optional<BodyDecoder.Factory> factory = codings.size() == 1
                && (codings.getFirst().equals("gzip") || codings.getFirst().equals("deflate"))
                ? BodyDecoder.Factory.getFactory(codings.getFirst()) : Optional.empty();
        if (factory.isEmpty()) {
            fail(ResponseRefusedException.coding());
            return null;
        }
        HttpResponse.BodySubscriber<Void> made = factory.get().create(new Decoded());
        made.onSubscribe(new Flow.Subscription() {
            @Override
            public void request(long n) {
                // the pieces are given as they arrive
            }

            @Override
            public void cancel() {
                // the decoder gave up: it says why to the subscriber of what it decodes
            }
        });
        return made;
    }

    // decoded bytes: counted, and refused past the most before they are kept
    private void take(ByteBuffer bytes) {
        if (isDone() || !bytes.hasRemaining()) {
            return;
        }
        size += bytes.remaining();
        if (size > maxBytes) {
            fail(ResponseRefusedException.tooLarge(maxBytes, bound));
            return;
        }
        write(bytes);
    }

    @Override
    public void onError(Throwable throwable) {
        synchronized (lock) {
            fail(throwable);
        }
    }

    @Override
    public void onComplete() {
        synchronized (lock) {
            if (isDone()) {
                return;
            }
            try {
                if (decoder != null) {
                    // a body that ends before its coding does fails here
                    decoder.onComplete();
                }
                if (!isDone()) {
                    finished();
                    completion.complete(null);
                }
            } catch (RuntimeException e) {
                fail(e);
            }
        }
    }

    private boolean isDone() {
        return stopped || completion.isDone();
    }

    // the first failure ends the body: nothing more is read of it
    private void fail(Throwable failure) {
        if (completion.isDone()) {
            return;
        }
        if (failure instanceof ResponseRefusedException refused) {
            refusal = refused;
        }
        release();
        completion.completeExceptionally(failure);
        Flow.Subscription current = subscription.get();
        if (current != null) {
            current.cancel();
        }
    }

    @Override
    public CompletionStage<Void> completion() {
        return completion;
    }

    @Override
    public Optional<ResponseRefusedException> refusal() {
        return Optional.ofNullable(refusal);
    }

    /**
     * Stops this handler: its subscription is cancelled, and it writes no more.
     */
    public void stop() {
        stopped = true;
        synchronized (lock) {
            release();
        }
        Flow.Subscription current = subscription.get();
        if (current != null) {
            current.cancel();
        }
    }

    // writes decoded bytes of the body, some remaining
    abstract void write(ByteBuffer bytes);

    // the body is whole
    abstract void finished();

    // gives back what write() holds open; called when the body fails or the handler stops, maybe more than once
    void release() {
    }

    // what the decoder gives
    private final class Decoded implements HttpResponse.BodySubscriber<Void> {

        @Override
        public CompletionStage<Void> getBody() {
            return completion;
        }

        @Override
        public void onSubscribe(Flow.Subscription subscribed) {
            subscribed.request(Long.MAX_VALUE);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            buffers.forEach(DecodingBodyHandler.this::take);
        }

        @Override
        public void onError(Throwable throwable) {
            fail(throwable);
        }

        @Override
        public void onComplete() {
            // the body is whole once the answer is
        }
    }
}
