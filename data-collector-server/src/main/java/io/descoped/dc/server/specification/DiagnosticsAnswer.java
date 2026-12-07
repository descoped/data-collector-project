package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.server.PrettyJson;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.List;

/**
 * The answer that lists the diagnostics of a specification, as JSON: {@code PUT /tasks} with a refused specification,
 * and {@code POST /specifications/validate}. A diagnostic is an object of {@code severity}, {@code code},
 * {@code address} (the address's text, or {@code null} when the diagnostic is about the whole specification or the
 * text), {@code field} ({@code null} when none), {@code range} ({@code start} and {@code end}, or {@code null} when
 * none), {@code line} and {@code column} (where in the text it is, from 1, or {@code null} when that is not known) and
 * {@code message}.
 */
public final class DiagnosticsAnswer {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String DIAGNOSTICS = "diagnostics";

    private DiagnosticsAnswer() {
    }

    /**
     * Answers {@code 400 Bad Request} with {@code {"diagnostics":[...]}}.
     *
     * @param exchange    the exchange
     * @param diagnostics the diagnostics
     */
    public static void refused(HttpServerExchange exchange, List<Diagnostic> diagnostics) {
        send(exchange, 400, refusal(diagnostics));
    }

    /**
     * Answers {@code 200 OK} with {@code {"valid":...,"diagnostics":[...]}}: valid when no diagnostic is an error.
     *
     * @param exchange    the exchange
     * @param diagnostics the diagnostics
     */
    public static void validated(HttpServerExchange exchange, List<Diagnostic> diagnostics) {
        send(exchange, 200, validation(diagnostics));
    }

    static String refusal(List<Diagnostic> diagnostics) {
        ObjectNode answer = JSON.createObjectNode();
        answer.set(DIAGNOSTICS, array(diagnostics));
        return PrettyJson.of(answer);
    }

    static String validation(List<Diagnostic> diagnostics) {
        ObjectNode answer = JSON.createObjectNode();
        answer.put("valid", diagnostics.stream().noneMatch(Diagnostic::isError));
        answer.set(DIAGNOSTICS, array(diagnostics));
        return PrettyJson.of(answer);
    }

    // the diagnostics as a JSON array, each an object as the class says
    static ArrayNode array(List<Diagnostic> diagnostics) {
        ArrayNode array = JSON.createArrayNode();
        diagnostics.forEach(diagnostic -> array.add(object(diagnostic)));
        return array;
    }

    // of the origin, the line and the column: its file is the body, or the path of a file the caller named
    private static ObjectNode object(Diagnostic diagnostic) {
        ObjectNode object = JSON.createObjectNode();
        object.put("severity", diagnostic.severity().name());
        object.put("code", diagnostic.code());
        object.put("address", diagnostic.address() == null ? null : diagnostic.address().toString());
        object.put("field", diagnostic.field());
        if (diagnostic.range() == null) {
            object.putNull("range");
        } else {
            ObjectNode range = object.putObject("range");
            range.put("start", diagnostic.range().start());
            range.put("end", diagnostic.range().end());
        }
        if (diagnostic.origin() == null) {
            object.putNull("line");
            object.putNull("column");
        } else {
            object.put("line", diagnostic.origin().line());
            object.put("column", diagnostic.origin().column());
        }
        object.put("message", diagnostic.message());
        return object;
    }

    private static void send(HttpServerExchange exchange, int status, String json) {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(json);
    }
}
