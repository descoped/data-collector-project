package io.descoped.dc.core.engine;

import com.github.mizosoft.methanol.MultipartBodyPublisher;
import io.descoped.dc.api.http.Request;
import io.descoped.dc.api.model.Form;
import io.descoped.dc.api.model.JwtIdentity;
import io.descoped.dc.api.model.Multipart;
import io.descoped.dc.api.model.Part;
import io.descoped.dc.api.model.RequestBody;
import io.descoped.dc.api.model.Sign;
import io.descoped.dc.api.model.Text;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.value.Values;

import java.net.http.HttpRequest;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Flow;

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

    private static final String CONTENT_TYPE = "Content-Type";
    private static final String FORM = "application/x-www-form-urlencoded";
    private static final String MULTIPART = "multipart/form-data;boundary=";

    private final Map<String, JwtIdentity> identities = new LinkedHashMap<>();
    private final Values values;
    private final GrantSigner signer;

    RequestBodies(Iterable<JwtIdentity> identities, Values values, GrantSigner signer) {
        identities.forEach(identity -> this.identities.put(identity.id(), identity));
        this.values = values;
        this.signer = signer;
    }

    /**
     * The body of a request; the {@code Content-Type} of a form or a multipart body is set on the builder.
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
            case Multipart multipart -> multipart(multipart, builder, variables);
        };
    }

    // the parts, each value and file name filled in
    private Flow.Publisher<ByteBuffer> multipart(Multipart multipart, Request.Builder builder,
                                                 Map<String, Object> variables) {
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
        builder.header(CONTENT_TYPE, MULTIPART + body.boundary());
        return body;
    }

    private Flow.Publisher<ByteBuffer> bytes(Value value, Sign sign, Map<String, Object> variables) {
        String text;
        if (sign == null) {
            text = values.fill(value, variables, "text");
        } else {
            Map<String, Object> signed = new LinkedHashMap<>(variables);
            signed.put(sign.bind(), signer.sign(identities.get(sign.identity()), variables));
            text = values.fill(value, signed, "token");
        }
        return HttpRequest.BodyPublishers.ofByteArray(text.getBytes());
    }
}
