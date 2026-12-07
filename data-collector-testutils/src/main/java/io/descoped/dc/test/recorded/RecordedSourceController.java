package io.descoped.dc.test.recorded;

import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Serves the recordings of {@link RecordedSource} under {@code /recorded/<name>/}.
 */
public class RecordedSourceController implements Controller {

    /**
     * Creates the controller; the test server creates it.
     */
    public RecordedSourceController() {
        // the recordings are in RecordedSource
    }

    @Override
    public String contextPath() {
        return RecordedSource.CONTEXT_PATH;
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
        // /recorded/<name>/<target>, with the path as it was sent (getRequestURI is not decoded) and the raw query
        String uri = exchange.getRequestURI();
        int start = uri.indexOf(RecordedSource.CONTEXT_PATH + "/");
        String path = start < 0 ? "" : uri.substring(start + RecordedSource.CONTEXT_PATH.length());
        int slash = path.indexOf('/', 1);
        if (slash < 0) {
            notFound(exchange, "No recording in the request path");
            return;
        }
        String name = path.substring(1, slash);
        String query = exchange.getQueryString();
        String target = path.substring(slash) + (query == null || query.isEmpty() ? "" : "?" + query);
        RecordedSource.Answer answer = RecordedSource.recording(name).answer(exchange.getRequestMethod().toString(), target);
        RecordedSource.recording(name).awaitRelease(exchange.getRequestMethod().toString(), target);
        if (answer == null) {
            notFound(exchange, "No recorded answer for " + exchange.getRequestMethod() + " " + target);
            return;
        }
        exchange.setStatusCode(answer.status());
        for (Map.Entry<String, List<String>> header : answer.headers().entrySet()) {
            exchange.getResponseHeaders().putAll(new HttpString(header.getKey()), header.getValue());
        }
        exchange.getResponseSender().send(ByteBuffer.wrap(answer.body()));
    }

    private static void notFound(HttpServerExchange exchange, String message) {
        exchange.setStatusCode(404);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain");
        exchange.getResponseSender().send(message);
    }
}
