package io.descoped.dc.server;

import io.undertow.server.HttpServerExchange;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * The segments of a request's path, for the endpoints that take a name in it.
 */
public final class RequestPaths {

    private RequestPaths() {
    }

    /**
     * The segments after the first, each percent-decoded on its own, so an encoded {@code /} stays inside its segment
     * and never divides the path. Nothing is normalized: {@code ..} is a segment like any other, for the caller's name
     * rule to refuse.
     *
     * @param exchange the exchange
     * @return the segments, empty for the path of the endpoint itself; a trailing {@code /} gives an empty last one;
     * nothing when a segment is not properly encoded
     */
    public static Optional<List<String>> below(HttpServerExchange exchange) {
        String uri = exchange.getRequestURI();
        if (exchange.isHostIncludedInRequestURI()) {
            uri = uri.substring(uri.indexOf('/', uri.indexOf("//") + 2));
        }
        String[] parts = uri.split("/", -1);
        List<String> segments = new ArrayList<>();
        // parts[0] is what stands before the first '/', and parts[1] names the endpoint
        for (int i = 2; i < parts.length; i++) {
            try {
                // in a path '+' is itself
                segments.add(URLDecoder.decode(parts[i].replace("+", "%2B"), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException _) {
                return Optional.empty();
            }
        }
        return Optional.of(segments);
    }
}
