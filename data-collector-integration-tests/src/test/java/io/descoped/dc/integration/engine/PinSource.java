package io.descoped.dc.integration.engine;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A made-up source on localhost for the pins of this package: pages of two, two and no entries under
 * {@code /items?page=<n>}, and the same under {@code /refused/items?page=<n>} except that page 1 answers 404. The same
 * pages answer under any other path. It keeps the line of each request it got: the method, the path and the query.
 */
final class PinSource implements AutoCloseable {

    private static final Map<String, String> PAGES = Map.of(
            "0", "{\"page\": {\"number\": 0}, \"items\": [{\"id\": \"1001\"}, {\"id\": \"1002\"}]}",
            "1", "{\"page\": {\"number\": 1}, \"items\": [{\"id\": \"1003\"}, {\"id\": \"1004\"}]}",
            "2", "{\"page\": {\"number\": 2}, \"items\": []}");

    private final HttpServer server;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    PinSource() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        server.createContext("/", this::answer);
        server.start();
    }

    // the base URL of the source
    String url() {
        return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort();
    }

    // the line of each request the source got, in order: the method, the path and the query, as sent
    List<String> requests() {
        return List.copyOf(requests);
    }

    private void answer(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getQuery();
        requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getRawPath()
                + (exchange.getRequestURI().getRawQuery() == null ? "" : "?" + exchange.getRequestURI().getRawQuery()));
        String page = query == null || !query.startsWith("page=") ? null : query.substring("page=".length());
        String body = PAGES.get(page);
        int status = body == null || ("/refused/items".equals(path) && "1".equals(page)) ? 404 : 200;
        byte[] bytes = (status == 200 ? body : "{\"error\": \"not found\"}").getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
