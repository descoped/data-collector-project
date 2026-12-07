package io.descoped.dc.core.controller;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.descoped.dc.core.service.TestService;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.Set;

public class TestController implements Controller {

    // the application gives a controller what its constructor takes; this one answers without either
    public TestController(DynamicConfiguration configuration, TestService testService) {
        // nothing is kept
    }

    @Override
    public String contextPath() {
        return "/test";
    }

    @Override
    public Set<HttpMethod> allowedMethods() {
        return Set.of(HttpMethod.GET);
    }

    @Override
    public void handleRequest(HttpServerExchange exchange) throws Exception {
        if (exchange.isInIoThread()) {
            exchange.dispatch(this);
            return;
        }

        if (true) {
            exchange.setStatusCode(200);
            return;
        }

        exchange.setStatusCode(404);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain");
        exchange.getResponseSender().send("Not found: " + exchange.getRequestPath());
    }

}
