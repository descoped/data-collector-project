package io.descoped.dc.application.controller;

import io.descoped.dc.application.spi.Controller;
import io.undertow.server.HttpHandler;
import io.undertow.server.HttpServerExchange;

import java.util.NavigableMap;

/**
 * Dispatches a request to the controller of its first path segment.
 */
public class DispatchController implements HttpHandler {

    private final NavigableMap<String, Controller> controllers;

    /**
     * Creates the dispatcher.
     *
     * @param controllers the controllers by context path
     */
    public DispatchController(NavigableMap<String, Controller> controllers) {
        this.controllers = controllers;
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        String requestPath = exchange.getRequestPath();
        // the first path segment names the controller, exactly: a segment no controller has is not found
        String segment = "/" + requestPath.substring(1).split("/", 2)[0];

        if ("/ping".equals(segment)) {
            new PingController().handleRequest(exchange);
            return;
        }

        Controller controller = controllers.get(segment);
        if (controller != null) {
            controller.handleRequest(exchange);
            return;
        }

        exchange.setStatusCode(404);
    }
}
