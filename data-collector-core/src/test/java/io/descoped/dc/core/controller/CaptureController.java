package io.descoped.dc.core.controller;

import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A source under {@code /capture} that writes down each request it receives, as one line: the method, the target
 * (the path after {@code /capture} and the query), the {@code Content-Type} and {@code x-pin} headers and the body. A
 * multipart boundary, which is random, is written as {@code BOUNDARY}, and the line ends of the body as {@code \r} and
 * {@code \n}. It answers 200 with {@code {"method": "<method>", "target": "<target>"}}, so a step after the request
 * can read what was sent; a target under {@code /array} with {@code [{"id": "1", "target": ...}, {"id": "2", ...}]};
 * and a target with {@code fail=<n>} in its query with 500 and {@code {"error": "<target>"}} the first n times it is
 * asked. Its endpoint needs the test server's authorization, as every endpoint but the sources'.
 */
public class CaptureController implements Controller {

    /**
     * The path the controller serves.
     */
    public static final String CONTEXT_PATH = "/capture";

    private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    private static final Map<String, Integer> ANSWERED = new ConcurrentHashMap<>();
    private static final Pattern BOUNDARY = Pattern.compile("boundary=([^;\\s]+)");
    private static final Pattern FAIL = Pattern.compile("[?&]fail=(\\d+)");
    private static final String ARRAY = "/array";

    /**
     * Forgets the requests received.
     */
    public static void reset() {
        REQUESTS.clear();
        ANSWERED.clear();
    }

    /**
     * The requests received since the last reset, in the order they arrived.
     *
     * @return one line per request
     */
    public static List<String> requests() {
        return List.copyOf(REQUESTS);
    }

    @Override
    public String contextPath() {
        return CONTEXT_PATH;
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.values());
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        if (exchange.isInIoThread()) {
            exchange.dispatch(this);
            return;
        }
        exchange.startBlocking();
        byte[] bytes = exchange.getInputStream().readAllBytes();
        String method = exchange.getRequestMethod().toString();
        String uri = exchange.getRequestURI();
        String query = exchange.getQueryString();
        String target = uri.substring(uri.indexOf(CONTEXT_PATH) + CONTEXT_PATH.length())
                + (query == null || query.isEmpty() ? "" : "?" + query);
        String contentType = exchange.getRequestHeaders().getFirst(Headers.CONTENT_TYPE);
        String body = new String(bytes, StandardCharsets.UTF_8);
        if (contentType != null) {
            Matcher boundary = BOUNDARY.matcher(contentType);
            if (boundary.find()) {
                body = body.replace(boundary.group(1), "BOUNDARY");
                contentType = contentType.replace(boundary.group(1), "BOUNDARY");
            }
        }
        REQUESTS.add(method + " " + target
                + " | content-type: " + contentType
                + " | x-pin: " + exchange.getRequestHeaders().getFirst("x-pin")
                + " | body: " + body.replace("\r", "\\r").replace("\n", "\\n"));

        String quoted = "\"" + target.replace("\"", "") + "\"";
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        Matcher fail = FAIL.matcher(target);
        if (fail.find() && ANSWERED.merge(target, 1, Integer::sum) <= Integer.parseInt(fail.group(1))) {
            exchange.setStatusCode(500);
            exchange.getResponseSender().send("{\"error\": " + quoted + "}");
        } else if (target.startsWith(ARRAY)) {
            exchange.setStatusCode(200);
            exchange.getResponseSender().send("[{\"id\": \"1\", \"target\": " + quoted + "}, {\"id\": \"2\", \"target\": " + quoted + "}]");
        } else {
            exchange.setStatusCode(200);
            exchange.getResponseSender().send("{\"method\": \"" + method + "\", \"target\": " + quoted + "}");
        }
    }
}
