package io.descoped.dc.test.controller;

import io.descoped.dc.api.http.Request;
import io.descoped.dc.application.spi.Controller;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;

/**
 * The test server's mock data: event lists, events and Atom feeds, as XML or JSON, and a large JSON array.
 */
public class MockDataController implements Controller {

    /**
     * Creates the controller; the test server creates it.
     */
    public MockDataController() {
        // no state
    }

    static final int ROOT_CONTEXT_PATH_ELEMENT_COUNT = 2; // requestPath is split to: [/, api, events]. Value of 2 means skip [/, api]

    @Override
    public String contextPath() {
        return "/api";
    }

    @Override
    public Set<Request.Method> allowedMethods() {
        return Set.of(Request.Method.GET, Request.Method.POST);
    }

    boolean isNotMethod(HttpServerExchange exchange, Request.Method... method) {
        return List.of(method).stream().noneMatch(m -> m == Request.Method.valueOf(exchange.getRequestMethod().toString()));
    }

    boolean isAuthorizeResourceWithAccessTokenContext(HttpServerExchange exchange, String endsWithContext) {
        if (isNotMethod(exchange, Request.Method.POST)) {
            return false;
        }
        String requestPath = exchange.getRequestPath();
        Deque<String> pathElements = new LinkedList<>(Arrays.asList(requestPath.split("/")));
        return pathElements.size() - ROOT_CONTEXT_PATH_ELEMENT_COUNT == 1 && requestPath.endsWith(endsWithContext);
    }

    boolean isListResourceWithContext(HttpServerExchange exchange, String endsWithContext) {
        if (isNotMethod(exchange, Request.Method.GET)) {
            return false;
        }
        String requestPath = exchange.getRequestPath();
        Deque<String> pathElements = new LinkedList<>(Arrays.asList(requestPath.split("/")));
        return pathElements.size() - ROOT_CONTEXT_PATH_ELEMENT_COUNT == 1 && requestPath.endsWith(endsWithContext);
    }

    boolean isItemResourceWithContext(HttpServerExchange exchange, String startsWithContext, int expectedPathElementCount) {
        if (isNotMethod(exchange, Request.Method.GET)) {
            return false;
        }
        String requestPath = exchange.getRequestPath();
        Deque<String> pathElements = new LinkedList<>(Arrays.asList(requestPath.split("/")));
        int pathElementCount = pathElements.size() - ROOT_CONTEXT_PATH_ELEMENT_COUNT;
        pathElements.pollLast();
        return pathElementCount == expectedPathElementCount && startsWithContext.substring(1).equalsIgnoreCase(pathElements.pollLast());
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        if (exchange.isInIoThread()) {
            exchange.dispatch(this);
            return;
        }

        if (isAuthorizeResourceWithAccessTokenContext(exchange, "/authorize")) {
            new AuthorizationResource().handle(exchange);
            return;
        }

        if (isListResourceWithContext(exchange, "/events")) {
            new EventListResource().handle(exchange);
            return;
        }

        if (isItemResourceWithContext(exchange, "/events", 2)) {
            new EventItemResource().handle(exchange);
            return;

        }
        if (isListResourceWithContext(exchange, "/atom")) {
            new AtomFeedResource().handle(exchange);
            return;
        }

        if (isListResourceWithContext(exchange, "/large-array")) {
            new LargeArrayResource().handle(exchange);
            return;
        }

        exchange.setStatusCode(404);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain");
        exchange.getResponseSender().send("Not found: " + exchange.getRequestPath());
    }

}
