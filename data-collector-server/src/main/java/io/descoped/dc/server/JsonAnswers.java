package io.descoped.dc.server;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

/**
 * The JSON answers of endpoints: an object, and a refusal as {@code {"message": "..."}}.
 */
public final class JsonAnswers {

    private static final ObjectMapper JSON = new ObjectMapper();

    private JsonAnswers() {
    }

    /**
     * A new, empty object to fill and answer with.
     *
     * @return the object
     */
    public static ObjectNode object() {
        return JSON.createObjectNode();
    }

    /**
     * Answers with an object.
     *
     * @param exchange the exchange
     * @param status   the status
     * @param answer   the object
     */
    public static void send(HttpServerExchange exchange, int status, ObjectNode answer) {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(PrettyJson.of(answer));
    }

    /**
     * Answers with {@code {"message": ...}}.
     *
     * @param exchange the exchange
     * @param status   the status
     * @param message  what is wrong; it shows no text of a body, of content or of configuration
     */
    public static void message(HttpServerExchange exchange, int status, String message) {
        ObjectNode answer = object();
        answer.put("message", message);
        send(exchange, status, answer);
    }
}
