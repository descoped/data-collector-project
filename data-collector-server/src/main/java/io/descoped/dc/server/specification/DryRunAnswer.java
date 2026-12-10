package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.server.PrettyJson;
import io.descoped.dc.server.limits.LimitsController;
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

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String STATE = "state";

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
        send(exchange, 200, PrettyJson.of(result(result, diagnostics)));
    }

    /**
     * Answers {@code 400 Bad Request} with {@code {"message": ...}}.
     *
     * @param exchange the exchange
     * @param message  what the request cannot do, and why
     */
    static void refused(HttpServerExchange exchange, String message) {
        ObjectNode answer = JSON.createObjectNode();
        answer.put("message", message);
        send(exchange, 400, PrettyJson.of(answer));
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
        value(answer, "next", result.next());
        answer.put("endOfStream", result.endOfStream());
        value(answer, "ends", result.ends());
        answer.put("keptPage", result.keptPage());
        answer.put("failure", result.failure());
        answer.put("redirect", result.redirect());
        crawl(answer, result.crawl());
        limits(answer, result.limits());
        answer.set("diagnostics", DiagnosticsAnswer.array(diagnostics));
        return answer;
    }

    // what a crawl would do with its entry; null for a request or a feed
    private static void crawl(ObjectNode parent, DryRun.CrawledEntry crawl) {
        if (crawl == null) {
            parent.putNull("crawl");
            return;
        }
        ObjectNode node = parent.putObject("crawl");
        node.put("url", crawl.url());
        node.put("depth", crawl.depth());
        node.put("outcome", crawl.outcome());
        value(node, "status", crawl.status());
        node.put("kind", crawl.kind());
        node.put("code", crawl.code());
        node.put("noindex", crawl.noindex());
        node.put("nofollow", crawl.nofollow());
        node.put("overridden", crawl.overridden());
        value(node, "links", crawl.links());
        ArrayNode listed = node.putArray("listed");
        for (DryRun.CrawledLink link : crawl.listed()) {
            ObjectNode one = listed.addObject();
            one.put("url", link.url());
            one.put("fate", link.fate());
        }
        node.put("robots", crawl.robots());
    }

    // the limits that would hold for the host of the request: the caps, the start, the text's signals and the state
    private static void limits(ObjectNode parent, DryRun.HostLimitsPreview limits) {
        if (limits == null) {
            parent.putNull("limits");
            return;
        }
        ObjectNode node = parent.putObject("limits");
        node.put("host", limits.host());
        value(node, "atOnce", limits.atOnce());
        value(node, "spacingMillis", limits.spacingMillis());
        value(node, "start", limits.start());
        ArrayNode busy = node.putArray("busyWhen");
        limits.busyWhen().forEach(busy::add);
        ArrayNode blocked = node.putArray("blockedWhen");
        limits.blockedWhen().forEach(blocked::add);
        value(node, "blockedUnderBytes", limits.blockedUnderBytes());
        value(node, "cost", limits.cost());
        if (limits.state() == null) {
            node.putNull(STATE);
        } else {
            LimitsController.host(node.putObject(STATE), limits.state());
        }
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
        ObjectNode defaults = node.putObject("defaultHeaders");
        request.defaults().forEach(defaults::put);
    }

    private static void stored(ObjectNode node, DryRun.Stored stored) {
        node.put("key", stored.key());
        // a record dc writes itself, a crawl's, has no content type
        if (stored.entry()) {
            node.put("resourceType", "entry");
        } else {
            node.put("resourceType", stored.contentType() == null ? "record" : "document");
        }
        node.put("contentType", stored.contentType());
        node.put("size", stored.size());
        node.put("sha256", stored.sha256());
        node.put("text", stored.text());
        values(node.putObject(STATE), stored.state());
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
        values.forEach((name, value) -> value(node, name, value));
    }

    private static void value(ObjectNode node, String name, Object value) {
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
    }

    private static void send(HttpServerExchange exchange, int status, String json) {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(json);
    }
}
