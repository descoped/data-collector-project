package io.descoped.dc.collectors.confluence.simulator;

import io.descoped.dc.testkit.simulator.SourceExchange;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What the gateway and the file host share of a request on the kit's host: a header by its name in any case, and an
 * answer with its content type and headers.
 */
final class Exchanges {

    private Exchanges() {
    }

    // the first value of a header, its name in any case, or null
    static String header(SourceExchange exchange, String name) {
        return exchange.headers().entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase(name))
                .map(header -> header.getValue().isEmpty() ? null : header.getValue().getFirst())
                .findFirst().orElse(null);
    }

    // answers with a text, and gives back its status
    static int send(SourceExchange exchange, int status, String contentType, String body, Map<String, String> headers)
            throws IOException {
        return send(exchange, status, contentType, body.getBytes(StandardCharsets.UTF_8), headers);
    }

    // answers with bytes, and gives back its status
    static int send(SourceExchange exchange, int status, String contentType, byte[] body, Map<String, String> headers)
            throws IOException {
        Map<String, List<String>> all = new LinkedHashMap<>();
        all.put("Content-Type", List.of(contentType));
        headers.forEach((name, value) -> all.put(name, List.of(value)));
        exchange.answer(status, all, body);
        return status;
    }
}
