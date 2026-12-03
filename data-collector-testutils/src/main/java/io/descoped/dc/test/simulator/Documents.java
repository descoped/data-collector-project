package io.descoped.dc.test.simulator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Helpers of the simulated sources: a document is a tree of maps, lists and values, written as XML (a list repeats its
 * element) or as JSON, so one made-up document answers either content type.
 */
final class Documents {

    static final ObjectMapper MAPPER = new ObjectMapper();
    static final String XML = "application/xml";
    static final String JSON = "application/json";
    static final String TEXT = "text/plain";

    private Documents() {
    }

    // the query's parameters, decoded, each with its values in order
    static Map<String, List<String>> query(String query) {
        Map<String, List<String>> parameters = new LinkedHashMap<>();
        if (query == null || query.isEmpty()) {
            return parameters;
        }
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String name = URLDecoder.decode(equals < 0 ? pair : pair.substring(0, equals), StandardCharsets.UTF_8);
            String value = equals < 0 ? "" : URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
            if (!name.isEmpty()) {
                parameters.computeIfAbsent(name, n -> new ArrayList<>()).add(value);
            }
        }
        return parameters;
    }

    static String first(Map<String, List<String>> parameters, String name) {
        List<String> values = parameters.get(name);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    // whether the request asks for XML: an Accept header that names xml
    static boolean wantsXml(HttpServerExchange exchange) {
        String accept = exchange.getRequestHeaders().getFirst(Headers.ACCEPT);
        return accept != null && accept.toLowerCase(Locale.ROOT).contains("xml");
    }

    // whether the Accept header is absent or names application/atom+xml, application/xml or application/json
    static boolean acceptable(HttpServerExchange exchange) {
        String accept = exchange.getRequestHeaders().getFirst(Headers.ACCEPT);
        if (accept == null || accept.isBlank()) {
            return true;
        }
        String lower = accept.toLowerCase(Locale.ROOT);
        return lower.contains("application/atom+xml") || lower.contains(XML) || lower.contains(JSON);
    }

    static String toJson(Object document) {
        try {
            return MAPPER.writeValueAsString(document);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    // the document under a root element; namespace null for none; prefix null for a default namespace
    static String toXml(String root, String namespace, String prefix, Map<String, ?> document) {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        element(xml, root, namespace, prefix, document);
        return xml.toString();
    }

    static void element(StringBuilder xml, String name, String namespace, String prefix, Object value) {
        if (value instanceof List<?> list) {
            for (Object item : list) {
                element(xml, name, namespace, prefix, item);
            }
            return;
        }
        if (value == null) {
            return;
        }
        String qualified = prefix == null ? name : prefix + ":" + name;
        xml.append('<').append(qualified);
        if (namespace != null) {
            xml.append(prefix == null ? " xmlns=\"" : " xmlns:" + prefix + "=\"").append(namespace).append('"');
        }
        xml.append('>');
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                element(xml, String.valueOf(entry.getKey()), null, prefix, entry.getValue());
            }
        } else {
            xml.append(escape(String.valueOf(value)));
        }
        xml.append("</").append(qualified).append('>');
    }

    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    // the number in a parameter, or null when it is missing or not a number
    static Long number(String value) {
        try {
            return value == null ? null : Long.valueOf(value);
        } catch (NumberFormatException _) {
            return null;
        }
    }

    static void send(HttpServerExchange exchange, int status, String contentType, String body) {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, contentType);
        exchange.getResponseSender().send(body, StandardCharsets.UTF_8);
    }
}
