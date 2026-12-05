package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.util.JsonParser;
import io.descoped.dc.core.executor.DryRun;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/**
 * The answer of {@code POST /specifications/dry-run}, as JSON: what the page would do ({@link DryRun.Result}) with the
 * warnings of the check, or a message when the dry run cannot be made. A value of a variable is written as JSON
 * writes it: a text, a number, a boolean or {@code null}; any other value as its text.
 */
final class DryRunAnswer {

    private static final JsonParser JSON = JsonParser.createJsonParser();

    private DryRunAnswer() {
    }

    /**
     * Answers {@code 200 OK} with what the page would do.
     *
     * @param exchange    the exchange
     * @param result      the result of the dry run
     * @param diagnostics the warnings of the check
     */
    static void tried(HttpServerExchange exchange, DryRun.Result result, List<Diagnostic> diagnostics) {
        send(exchange, 200, JSON.toPrettyJSON(result(result, diagnostics)));
    }

    /**
     * Answers {@code 400 Bad Request} with {@code {"message": ...}}.
     *
     * @param exchange the exchange
     * @param message  what the dry run cannot do, and why
     */
    static void refused(HttpServerExchange exchange, String message) {
        ObjectNode answer = JSON.createObjectNode();
        answer.put("message", message);
        send(exchange, 400, JSON.toPrettyJSON(answer));
    }

    static ObjectNode result(DryRun.Result result, List<Diagnostic> diagnostics) {
        ObjectNode answer = JSON.createObjectNode();
        answer.put("function", result.function());
        request(answer, "request", result.request());
        ArrayNode items = answer.putArray("items");
        for (DryRun.Item item : result.items()) {
            ObjectNode itemNode = items.addObject();
            itemNode.put("position", item.position());
            ArrayNode stored = itemNode.putArray("stored");
            item.stored().forEach(document -> stored(stored.addObject(), document));
            calls(itemNode.putArray("calls"), item.calls());
        }
        calls(answer.putArray("calls"), result.calls());
        values(answer.putObject("next"), result.next());
        answer.put("endOfStream", result.endOfStream());
        if (result.until() == null) {
            answer.putNull("until");
        } else {
            answer.put("until", result.until());
        }
        answer.put("keptPage", result.keptPage());
        answer.put("failure", result.failure());
        answer.set("diagnostics", DiagnosticsAnswer.array(diagnostics));
        return answer;
    }

    private static void request(ObjectNode parent, String name, DryRun.SentRequest request) {
        if (request == null) {
            parent.putNull(name);
            return;
        }
        ObjectNode node = parent.putObject(name);
        node.put("method", request.method());
        node.put("url", request.url());
        ObjectNode headers = node.putObject("headers");
        request.headers().forEach((header, values) -> {
            ArrayNode array = headers.putArray(header);
            values.forEach(array::add);
        });
        node.put("auth", request.auth());
    }

    private static void stored(ObjectNode node, DryRun.Stored stored) {
        node.put("key", stored.key());
        node.put("resourceType", stored.entry() ? "entry" : "document");
        node.put("contentType", stored.contentType());
        node.put("size", stored.size());
        node.put("sha256", stored.sha256());
        node.put("text", stored.text());
        values(node.putObject("state"), stored.state());
    }

    private static void calls(ArrayNode array, List<DryRun.ReportedCall> calls) {
        for (DryRun.ReportedCall call : calls) {
            ObjectNode node = array.addObject();
            node.put("function", call.function());
            values(node.putObject("arguments"), call.arguments());
            request(node, "request", call.request());
        }
    }

    private static void values(ObjectNode node, Map<String, Object> values) {
        values.forEach((name, value) -> {
            switch (value) {
                case null -> node.putNull(name);
                case String text -> node.put(name, text);
                case Boolean bool -> node.put(name, bool);
                case Integer number -> node.put(name, number);
                case Long number -> node.put(name, number);
                case Double number -> node.put(name, number);
                case BigDecimal number -> node.put(name, number);
                default -> node.put(name, value.toString());
            }
        });
    }

    private static void send(HttpServerExchange exchange, int status, String json) {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(json);
    }
}
