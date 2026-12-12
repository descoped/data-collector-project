package io.descoped.dc.test.simulator;

import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Helpers of the simulated sources of the test server, on Undertow: what the kit's
 * {@link io.descoped.dc.testkit.simulator.Documents} gives a source of the kit, for a source the test server serves
 * itself. The documents are the kit's.
 */
public final class Documents {

    /**
     * The media type of XML.
     */
    public static final String XML = io.descoped.dc.testkit.simulator.Documents.XML;

    /**
     * The media type of JSON.
     */
    public static final String JSON = io.descoped.dc.testkit.simulator.Documents.JSON;

    /**
     * The media type of plain text.
     */
    public static final String TEXT = io.descoped.dc.testkit.simulator.Documents.TEXT;

    private Documents() {
    }

    /**
     * The parameters of a query, decoded, each with its values in order.
     *
     * @param query the query, as sent, or {@code null}
     * @return the values by name
     */
    public static Map<String, List<String>> query(String query) {
        return io.descoped.dc.testkit.simulator.Documents.query(query);
    }

    /**
     * The first value of a parameter.
     *
     * @param parameters the parameters
     * @param name       the name
     * @return the value, or {@code null} when there is none
     */
    public static String first(Map<String, List<String>> parameters, String name) {
        return io.descoped.dc.testkit.simulator.Documents.first(parameters, name);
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
        return io.descoped.dc.testkit.simulator.Documents.toJson(document);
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
        return io.descoped.dc.testkit.simulator.Documents.toXml(root, namespace, prefix, document);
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
        io.descoped.dc.testkit.simulator.Documents.element(xml, name, namespace, prefix, value);
    }

    /**
     * A text with the characters of XML's markup escaped.
     *
     * @param text the text
     * @return the escaped text
     */
    public static String escape(String text) {
        return io.descoped.dc.testkit.simulator.Documents.escape(text);
    }

    /**
     * The number in a parameter.
     *
     * @param value the value, or {@code null}
     * @return the number, or {@code null} when it is missing or not a number
     */
    public static Long number(String value) {
        return io.descoped.dc.testkit.simulator.Documents.number(value);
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
