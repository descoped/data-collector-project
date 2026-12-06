package io.descoped.dc.core.engine;

import com.github.mizosoft.methanol.MultipartBodyPublisher;
import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Part;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.value.Values;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The body of a request, made once before its first attempt: a text is the template
 * filled in, in the platform's charset, with no {@code Content-Type}; a form is the same with the {@code Content-Type}
 * {@code application/x-www-form-urlencoded}, its values not encoded. A signed body is filled with the grant of its
 * identity under its name. A multipart body sends its parts, each value and file name filled in, with the
 * {@code Content-Type} {@code multipart/form-data} and a random boundary: a text part is sent in UTF-8 whatever charset
 * it names, and a file part is the value in the platform's charset, with no
 * {@code Content-Type} of its own. A request without a body sends an empty one.
 */
final class RequestBodies {

    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String MULTIPART = "multipart/form-data;boundary=";
    private static final byte[] NONE = new byte[0];

    private final Map<String, JwtIdentity> identities = new LinkedHashMap<>();
    private final Values values;
    private final GrantSigner signer;

    RequestBodies(Iterable<JwtIdentity> identities, Values values, GrantSigner signer) {
        identities.forEach(identity -> this.identities.put(identity.id(), identity));
        this.values = values;
        this.signer = signer;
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
         * @throws ExecutionException when the publisher fails or does not end in time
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
                throw new ExecutionException(e);
            } catch (java.util.concurrent.ExecutionException | TimeoutException e) {
                throw new ExecutionException("The body of the request could not be read to sign it", e);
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
         * The {@code Content-Type} and the size of the bytes; the bytes, which may hold a signed grant, are not shown.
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
     * @return the body
     */
    Body body(RequestBody body, Map<String, Object> variables) {
        return switch (body) {
            case null -> new Body(HttpRequest.BodyPublishers.noBody(), null, NONE);
            case Text(var value, var sign) -> bytes(value, sign, variables, null);
            case Form(var value, var sign) -> bytes(value, sign, variables, FORM);
            case Multipart multipart -> multipart(multipart, variables);
        };
    }

    // the parts, each value and file name filled in
    private Body multipart(Multipart multipart, Map<String, Object> variables) {
        MultipartBodyPublisher.Builder parts = MultipartBodyPublisher.newBuilder();
        for (Part part : multipart.parts()) {
            String value = values.fill(part.value(), variables, "parts[" + part.name() + "]");
            if (part.file() == null) {
                parts.textPart(part.name(), value);
            } else {
                parts.formPart(part.name(), values.fill(part.file(), variables, "parts[" + part.name() + "].file"),
                        HttpRequest.BodyPublishers.ofByteArray(value.getBytes()));
            }
        }
        MultipartBodyPublisher body = parts.build();
        return new Body(body, MULTIPART + body.boundary(), null);
    }

    private Body bytes(Value value, Sign sign, Map<String, Object> variables, String contentType) {
        String text;
        if (sign == null) {
            text = values.fill(value, variables, "text");
        } else {
            Map<String, Object> signed = new LinkedHashMap<>(variables);
            signed.put(sign.bind(), signer.sign(identities.get(sign.identity()), variables));
            text = values.fill(value, signed, "token");
        }
        byte[] bytes = text.getBytes();
        return new Body(HttpRequest.BodyPublishers.ofByteArray(bytes), contentType, bytes);
    }
}
