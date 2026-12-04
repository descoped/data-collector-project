package io.descoped.dc.core.engine;

import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.model.Value;

import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Flow;

/**
 * The body of a request, made once before its first attempt, as today's engine makes it: a text is the template
 * filled in, in the platform's charset, with no {@code Content-Type}; a form is the same with the {@code Content-Type}
 * {@code application/x-www-form-urlencoded}, its values not encoded. A signed body is filled with the grant of its
 * identity under its name. A request without a body sends an empty one.
 */
final class RequestBodies {

    private static final String CONTENT_TYPE = "Content-Type";
    private static final String FORM = "application/x-www-form-urlencoded";

    private final Map<String, JwtIdentity> identities = new LinkedHashMap<>();
    private final Expressions expressions;
    private final GrantSigner signer;

    RequestBodies(Iterable<JwtIdentity> identities, Expressions expressions, GrantSigner signer) {
        identities.forEach(identity -> this.identities.put(identity.id(), identity));
        this.expressions = expressions;
        this.signer = signer;
    }

    /**
     * The body of a request; a form's {@code Content-Type} is set on the builder.
     *
     * @param body      the body, or {@code null}
     * @param variables the variables
     * @param builder   the request's builder
     * @return the body
     */
    Flow.Publisher<ByteBuffer> body(RequestBody body, Map<String, Object> variables, Request.Builder builder) {
        return switch (body) {
            case null -> HttpRequest.BodyPublishers.noBody();
            case Text text -> bytes(text.value(), text.sign(), variables);
            case Form form -> {
                builder.header(CONTENT_TYPE, FORM);
                yield bytes(form.value(), form.sign(), variables);
            }
            case Multipart _ -> throw new UnsupportedOperationException(
                    "The engine that runs the model does not send a multipart body yet");
        };
    }

    private Flow.Publisher<ByteBuffer> bytes(Value value, Sign sign, Map<String, Object> variables) {
        String text;
        if (sign == null) {
            text = expressions.fill(value, variables, "text");
        } else {
            Map<String, Object> signed = new LinkedHashMap<>(variables);
            signed.put(sign.bind(), signer.sign(identities.get(sign.identity()), variables));
            text = expressions.fill(value, signed, "token");
        }
        return HttpRequest.BodyPublishers.ofByteArray(text.getBytes());
    }
}
