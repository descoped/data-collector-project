package io.descoped.dc.core.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.application.spi.Controller;
import io.descoped.dc.application.spi.HttpMethod;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.util.Set;

import static java.net.HttpURLConnection.HTTP_NO_CONTENT;
import static java.net.HttpURLConnection.HTTP_OK;

public class LoopbackController implements Controller {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Override
    public String contextPath() {
        return "/echo";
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
        ObjectNode objectNode = JSON.createObjectNode();

        {
            ObjectNode childObjectNode = JSON.createObjectNode();
            exchange.getRequestHeaders().getHeaderNames().forEach(h -> {
                exchange.getRequestHeaders().eachValue(h).forEach(v -> {
                    childObjectNode.put(h.toString(), v);
                });
            });
            objectNode.set("request-headers", childObjectNode);
        }

        {
            ObjectNode childObjectNode = JSON.createObjectNode();
            childObjectNode.put("uri", exchange.getRequestURI());
            childObjectNode.put("method", exchange.getRequestMethod().toString());
            childObjectNode.put("statusCode", String.valueOf(exchange.getStatusCode()));
            childObjectNode.put("isSecure", Boolean.valueOf(exchange.isSecure()).toString());
            childObjectNode.put("sourceAddress", exchange.getSourceAddress().toString());
            objectNode.set("request-info", childObjectNode);
        }

        {
            ObjectNode childObjectNode = JSON.createObjectNode();
            exchange.requestCookies().forEach(cookie -> {
                childObjectNode.put(cookie.getName(), cookie.getValue());
            });
            objectNode.set("cookies", childObjectNode);
        }

        {
            ObjectNode childObjectNode = JSON.createObjectNode();
            exchange.getPathParameters().entrySet().forEach(e -> {
                childObjectNode.put(e.getKey(), e.getValue().element());
            });
            objectNode.set("path-parameters", childObjectNode);
        }

        {
            objectNode.put("queryString", exchange.getQueryString());
            ObjectNode childObjectNode = JSON.createObjectNode();
            exchange.getQueryParameters().entrySet().forEach(e -> {
                childObjectNode.put(e.getKey(), e.getValue().element());
            });
            objectNode.set("query-parameters", childObjectNode);
        }

        {
            objectNode.put("contentLength", String.valueOf(exchange.getRequestContentLength()));
            ObjectNode childObjectNode = JSON.createObjectNode();
            exchange.getRequestReceiver().receiveFullBytes((httpServerExchange, bytes) -> childObjectNode.put("payload", new String(bytes)));
            objectNode.set("request-body", childObjectNode);
        }

        {
            ObjectNode childObjectNode = JSON.createObjectNode();
            exchange.getResponseHeaders().getHeaderNames().forEach(h -> {
                exchange.getResponseHeaders().eachValue(h).forEach(v -> {
                    childObjectNode.put(h.toString(), v);
                });
            });
            objectNode.set("response-headers", childObjectNode);
        }

        {
            ObjectNode childObjectNode = JSON.createObjectNode();
            exchange.responseCookies().forEach(cookie -> {
                childObjectNode.put(cookie.getName(), cookie.getValue());
            });
            objectNode.set("response-cookies", childObjectNode);
        }

        if ("GET".equalsIgnoreCase(exchange.getRequestMethod().toString()))
            exchange.setStatusCode(HTTP_OK);
        else if ("POST".equalsIgnoreCase(exchange.getRequestMethod().toString()))
            exchange.setStatusCode(HTTP_NO_CONTENT);
        else
            throw new UnsupportedOperationException("Method " + exchange.getRequestMethod() + " not supported!");

        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
        exchange.getResponseSender().send(JSON.writerWithDefaultPrettyPrinter().writeValueAsString(objectNode));
    }
}
