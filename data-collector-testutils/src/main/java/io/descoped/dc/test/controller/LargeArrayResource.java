package io.descoped.dc.test.controller;

import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/*
 * A large JSON array, written item by item so the server never holds it: /api/large-array?items=N&payloadBytes=K gives
 * [{"id":1,"payload":"aaa…"},…,{"id":N,…}] with K letters in each payload. For runs that stream a big file (the
 * baseline of the modernisation plan); the content is the same for the same parameters. Neither parameter has an
 * upper bound: one payload is held in memory, so the caller chooses a size the test server can hold.
 */
class LargeArrayResource extends AbstractResource {

    LargeArrayResource() {
    }

    @Override
    void handle(HttpServerExchange exchange) {
        int items = Math.max(0, getQueryParam(exchange.getQueryParameters(), "items", 1000));
        int payloadBytes = Math.max(0, getQueryParam(exchange.getQueryParameters(), "payloadBytes", 1024));
        byte[] payload = new byte[payloadBytes];
        for (int i = 0; i < payloadBytes; i++) {
            payload[i] = (byte) ('a' + i % 26);
        }
        exchange.setStatusCode(200);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, APPLICATION_JSON);
        exchange.startBlocking();
        try (OutputStream out = new BufferedOutputStream(exchange.getOutputStream(), 64 * 1024)) {
            out.write('[');
            for (int id = 1; id <= items; id++) {
                if (id > 1) {
                    out.write(',');
                }
                out.write(("{\"id\":" + id + ",\"payload\":\"").getBytes(StandardCharsets.UTF_8));
                out.write(payload);
                out.write("\"}".getBytes(StandardCharsets.UTF_8));
            }
            out.write(']');
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
