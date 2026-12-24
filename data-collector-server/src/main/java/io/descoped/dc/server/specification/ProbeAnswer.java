package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.Probe;
import io.descoped.dc.server.JsonAnswers;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * The answer of {@code POST /specifications/probe}, as JSON: the request dc sent for the function and what the source
 * answered ({@link Probe.Result}), with the warnings of the check. At most {@value #MOST_BODY} bytes of the body are
 * given: as {@code body} when they are UTF-8 text, or else as {@code bodyBase64}.
 */
final class ProbeAnswer {

    /** The most bytes of a body the answer gives. */
    static final int MOST_BODY = 1 << 20;

    private ProbeAnswer() {
    }

    /**
     * The answer of a probe.
     *
     * @param result      what the probe gave
     * @param diagnostics the warnings of the check
     * @return the answer
     */
    static ObjectNode of(Probe.Result result, List<Diagnostic> diagnostics) {
        ObjectNode answer = JsonAnswers.object();
        answer.put("function", result.function());
        Probe.Sent sent = result.request();
        if (sent == null) {
            answer.putNull("request");
        } else {
            ObjectNode request = answer.putObject("request");
            request.put("method", sent.method());
            request.put("url", sent.url());
            headers(request.putObject("headers"), sent.headers());
        }
        Probe.Answer given = result.answer();
        if (given == null) {
            answer.putNull("response");
        } else {
            ObjectNode response = answer.putObject("response");
            response.put("status", given.status());
            response.put("finalUrl", given.finalUrl());
            response.put("redirects", given.redirects());
            headers(response.putObject("headers"), given.headers());
            response.put("contentType", given.contentType());
            byte[] body = given.body();
            response.put("bytes", body.length);
            response.put("truncated", body.length > MOST_BODY);
            byte[] shown = body.length > MOST_BODY ? Arrays.copyOf(body, MOST_BODY) : body;
            String text = text(shown, body.length > MOST_BODY);
            response.put("body", text);
            response.put("bodyBase64", text == null ? Base64.getEncoder().encodeToString(shown) : null);
        }
        answer.put("failure", result.failure());
        answer.set("diagnostics", DiagnosticsAnswer.array(diagnostics));
        return answer;
    }

    private static void headers(ObjectNode node, Map<String, List<String>> headers) {
        headers.forEach((name, values) -> {
            ArrayNode array = node.putArray(name);
            values.forEach(array::add);
        });
    }

    // the bytes as text when they are UTF-8; a cut may fall within a character, so up to three bytes at the end of a
    // cut body are left out to find its last whole one
    private static String text(byte[] bytes, boolean cut) {
        for (int dropped = 0; dropped <= (cut ? 3 : 0) && dropped <= bytes.length; dropped++) {
            try {
                return StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(bytes, 0, bytes.length - dropped))
                        .toString();
            } catch (CharacterCodingException _) {
                // not text, or cut within a character
            }
        }
        return null;
    }
}
