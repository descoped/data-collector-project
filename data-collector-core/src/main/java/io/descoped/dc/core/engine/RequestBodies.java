package io.descoped.dc.core.engine;

import com.github.mizosoft.methanol.MultipartBodyPublisher;
import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Part;
import io.descoped.dc.api.model.api.RequestBody;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.core.value.Values;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.nio.charset.Charset;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The body of a request, made once before its first attempt: a text is the template
 * filled in, in the platform's charset, with no {@code Content-Type}; a form is the same with the {@code Content-Type}
 * {@code application/x-www-form-urlencoded}, its values not encoded. A multipart body sends its parts, each value and file name filled in, with the
 * {@code Content-Type} {@code multipart/form-data} and a random boundary: a text part is sent in UTF-8 whatever charset
 * it names, and a file part is the value in the platform's charset, with no
 * {@code Content-Type} of its own. A request without a body sends an empty one.
 * <p>
 * A text and a form are made as bytes, with no {@code String} of a secret they read, published as they are with no
 * copy ({@link InPlace}), and the request that sends them wipes them when it is over ({@link Body#wipe}). A multipart
 * body is its publisher's: its parts are copies it keeps, which cannot be wiped.
 */
public final class RequestBodies {

    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String MULTIPART = "multipart/form-data;boundary=";
    private static final byte[] NONE = new byte[0];

    private final Values values;

    public RequestBodies(Values values) {
        this.values = values;
    }

    /**
     * A body as it is sent: what publishes it, its {@code Content-Type}, and its bytes when they are at hand.
     *
     * @param publisher   what publishes the body, which can be read more than once
     * @param contentType the {@code Content-Type} the body sets, or {@code null} for none
     * @param bytes       the bytes, or {@code null} for a multipart body, whose bytes its publisher gives
     */
    record Body(Flow.Publisher<ByteBuffer> publisher, String contentType, byte[] bytes) {

        /**
         * The bytes of the body, as they are sent: read from its publisher when they are not at hand.
         *
         * @param timeout how long reading them may take
         * @return the bytes
         * @throws RunFailedException when the publisher fails or does not end in time
         */
        byte[] read(Duration timeout) {
            if (bytes != null) {
                return bytes.clone();
            }
            CompletableFuture<byte[]> done = new CompletableFuture<>();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            publisher.subscribe(new Flow.Subscriber<>() {
                @Override
                public void onSubscribe(Flow.Subscription subscription) {
                    subscription.request(Long.MAX_VALUE);
                }

                @Override
                public void onNext(ByteBuffer buffer) {
                    byte[] part = new byte[buffer.remaining()];
                    buffer.get(part);
                    synchronized (out) {
                        out.writeBytes(part);
                    }
                }

                @Override
                public void onError(Throwable throwable) {
                    done.completeExceptionally(throwable);
                }

                @Override
                public void onComplete() {
                    synchronized (out) {
                        done.complete(out.toByteArray());
                    }
                }
            });
            try {
                return done.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RunFailedException(e);
            } catch (ExecutionException | TimeoutException e) {
                throw new RunFailedException("The body of the request could not be read to sign it", e);
            }
        }

        /**
         * Wipes the bytes, which the publisher reads: for a body that held a secret, once its request is over.
         */
        void wipe() {
            if (bytes != null) {
                Arrays.fill(bytes, (byte) 0);
            }
        }

        /**
         * Whether the other is a body with the same publisher, {@code Content-Type} and bytes.
         *
         * @param other the other
         * @return whether they are equal
         */
        @Override
        public boolean equals(Object other) {
            return other instanceof Body(var otherPublisher, var otherContentType, var otherBytes)
                    && Objects.equals(publisher, otherPublisher) && Objects.equals(contentType, otherContentType)
                    && Arrays.equals(bytes, otherBytes);
        }

        /**
         * The hash of the publisher, the {@code Content-Type} and the bytes.
         *
         * @return the hash
         */
        @Override
        public int hashCode() {
            return 31 * Objects.hash(publisher, contentType) + Arrays.hashCode(bytes);
        }

        /**
         * The {@code Content-Type} and the size of the bytes; the bytes, which may hold a grant or a secret, are not
         * shown.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return "Body[contentType=" + contentType + ", bytes="
                    + (bytes == null ? "from its publisher" : bytes.length + " bytes") + "]";
        }
    }

    /**
     * The body of a request.
     *
     * @param body      the body, or {@code null}
     * @param variables the variables
     * @param read      told the name of each secret the body reads
     * @return the body
     */
    Body body(RequestBody body, Map<String, Object> variables, Consumer<String> read) {
        return switch (body) {
            case null -> new Body(HttpRequest.BodyPublishers.noBody(), null, NONE);
            case Text(var value) -> bytes(value, variables, null, read);
            case Form(var value) -> bytes(value, variables, FORM, read);
            case Multipart multipart -> multipart(multipart, variables, read);
        };
    }

    // the parts, each value and file name filled in
    private Body multipart(Multipart multipart, Map<String, Object> variables, Consumer<String> read) {
        MultipartBodyPublisher.Builder parts = MultipartBodyPublisher.newBuilder();
        for (Part part : multipart.parts()) {
            String value = values.fill(part.value(), variables, "parts[" + part.name() + "]", read);
            if (part.file() == null) {
                parts.textPart(part.name(), value);
            } else {
                parts.formPart(part.name(), values.fill(part.file(), variables, "parts[" + part.name() + "].file",
                                read),
                        HttpRequest.BodyPublishers.ofByteArray(value.getBytes()));
            }
        }
        MultipartBodyPublisher body = parts.build();
        return new Body(body, MULTIPART + body.boundary(), null);
    }

    /**
     * A body a connector's walk gave, as it gave it: the body keeps the array.
     *
     * @param bytes       the body
     * @param contentType its {@code Content-Type}
     * @return the body
     */
    public static Body raw(byte[] bytes, String contentType) {
        return new Body(new InPlace(bytes), contentType, bytes);
    }

    /**
     * The body of a form dc made itself: a token request of an {@code oauth} login.
     *
     * @param bytes the form, encoded; the body keeps the array, which is wiped when its request is over
     * @return the body
     */
    static Body form(byte[] bytes) {
        return new Body(new InPlace(bytes), FORM, bytes);
    }

    private Body bytes(Value value, Map<String, Object> variables, String contentType, Consumer<String> read) {
        byte[] bytes = values.fillBytes(value, variables, "text", read, Charset.defaultCharset());
        return new Body(new InPlace(bytes), contentType, bytes);
    }

    /**
     * Publishes an array as it is, with no copy, as one buffer for each subscriber. {@code java.net.http}'s publisher of
     * an array copies it into buffers of its own for each subscriber, which nothing wipes, so the array dc wipes when
     * the request is over would not be the body's one copy on the heap. The client writes the buffer to its connection
     * as it is (in plain HTTP the JDK copies it into native memory to write it; TLS encrypts it into buffers of its
     * own).
     */
    static final class InPlace implements HttpRequest.BodyPublisher {

        private final byte[] bytes;

        /**
         * The publisher of an array, which it never copies.
         *
         * @param bytes the array, which the caller wipes when the request is over
         */
        InPlace(byte[] bytes) {
            this.bytes = Objects.requireNonNull(bytes, "bytes");
        }

        @Override
        public long contentLength() {
            return bytes.length;
        }

        @Override
        public void subscribe(Flow.Subscriber<? super ByteBuffer> subscriber) {
            AtomicBoolean done = new AtomicBoolean();
            subscriber.onSubscribe(new Flow.Subscription() {
                @Override
                public void request(long n) {
                    if (!done.compareAndSet(false, true)) {
                        return;
                    }
                    if (n <= 0) {
                        subscriber.onError(new IllegalArgumentException("A subscriber requests at least one buffer"));
                        return;
                    }
                    if (bytes.length > 0) {
                        // writable, as the JDK's own are: its HTTP/3 slices only a buffer that has an array
                        subscriber.onNext(ByteBuffer.wrap(bytes));
                    }
                    subscriber.onComplete();
                }

                @Override
                public void cancel() {
                    done.set(true);
                }
            });
        }

        /**
         * The size, never the bytes.
         *
         * @return the text
         */
        @Override
        public String toString() {
            return "InPlace[" + bytes.length + " bytes]";
        }
    }
}
