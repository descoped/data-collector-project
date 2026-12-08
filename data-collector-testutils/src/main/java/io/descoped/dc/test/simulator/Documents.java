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
public final class Documents {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * The media type of XML.
     */
    public static final String XML = "application/xml";

    /**
     * The media type of JSON.
     */
    public static final String JSON = "application/json";

    /**
     * The media type of plain text.
     */
    public static final String TEXT = "text/plain";

    private Documents() {
    }

    /**
     * The parameters of a query, decoded, each with its values in order.
     *
     * @param query the query, as sent, or {@code null}
     * @return the values by name
     */
    public static Map<String, List<String>> query(String query) {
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

    /**
     * The first value of a parameter.
     *
     * @param parameters the parameters
     * @param name       the name
     * @return the value, or {@code null} when there is none
     */
    public static String first(Map<String, List<String>> parameters, String name) {
        List<String> values = parameters.get(name);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    /**
     * Whether the request asks for XML: an {@code Accept} header that names xml.
     *
     * @param exchange the exchange
     * @return whether it does
     */
    public static boolean wantsXml(HttpServerExchange exchange) {
        String accept = exchange.getRequestHeaders().getFirst(Headers.ACCEPT);
        return accept != null && accept.toLowerCase(Locale.ROOT).contains("xml");
    }

    /**
     * Whether the {@code Accept} header is absent or names Atom, XML or JSON.
     *
     * @param exchange the exchange
     * @return whether it is
     */
    public static boolean acceptable(HttpServerExchange exchange) {
        String accept = exchange.getRequestHeaders().getFirst(Headers.ACCEPT);
        if (accept == null || accept.isBlank()) {
            return true;
        }
        String lower = accept.toLowerCase(Locale.ROOT);
        return lower.contains("application/atom+xml") || lower.contains(XML) || lower.contains(JSON);
    }

    /**
     * A document as JSON.
     *
     * @param document the document
     * @return the JSON
     */
    public static String toJson(Object document) {
        try {
            return MAPPER.writeValueAsString(document);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * A document as XML under a root element.
     *
     * @param root      the name of the root element
     * @param namespace its namespace, or {@code null} for none
     * @param prefix    the prefix of the namespace, or {@code null} for a default one
     * @param document  the document
     * @return the XML
     */
    public static String toXml(String root, String namespace, String prefix, Map<String, ?> document) {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
        element(xml, root, namespace, prefix, document);
        return xml.toString();
    }

    /**
     * Appends the element of a value to XML: a list repeats the element, a map nests, {@code null} appends nothing.
     *
     * @param xml       what is appended to
     * @param name      the element's name
     * @param namespace its namespace, or {@code null} for none
     * @param prefix    the prefix, or {@code null} for none
     * @param value     the value
     */
    public static void element(StringBuilder xml, String name, String namespace, String prefix, Object value) {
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

    /**
     * A text with the characters of XML's markup escaped.
     *
     * @param text the text
     * @return the escaped text
     */
    public static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    /**
     * The number in a parameter.
     *
     * @param value the value, or {@code null}
     * @return the number, or {@code null} when it is missing or not a number
     */
    public static Long number(String value) {
        try {
            return value == null ? null : Long.valueOf(value);
        } catch (NumberFormatException _) {
            return null;
        }
    }

    /**
     * Answers an exchange.
     *
     * @param exchange    the exchange
     * @param status      the status code
     * @param contentType the content type
     * @param body        the body
     */
    public static void send(HttpServerExchange exchange, int status, String contentType, String body) {
        exchange.setStatusCode(status);
        exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, contentType);
        exchange.getResponseSender().send(body, StandardCharsets.UTF_8);
    }
}
