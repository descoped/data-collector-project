package io.descoped.dc.test.simulator;

import io.undertow.server.HttpServerExchange;

import java.io.IOException;

/**
 * One simulated source: it answers the requests under its base path.
 */
public interface SimulatedSource {

    /**
     * Answers a request.
     *
     * @param exchange the exchange, dispatched off the IO thread and blocking
     * @param path     the request path below the source's base path, as sent, starting with {@code /}
     * @throws IOException when the request cannot be read or the answer cannot be written
     */
    void handle(HttpServerExchange exchange, String path) throws IOException;
}
