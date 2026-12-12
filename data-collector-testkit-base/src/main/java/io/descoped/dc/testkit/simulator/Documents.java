package io.descoped.dc.testkit.simulator;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Helpers of a simulator of a source: a document is a tree of maps, lists and values, written as XML (a list repeats
 * its element) or as JSON, so one made-up document answers either content type; and what a request asks for, read
 * from its query and its {@code Accept}.
 * <pre>{@code
 * Map<String, Object> page = new LinkedHashMap<>();
 * page.put("entry", List.of(Map.of("id", "1"), Map.of("id", "2")));
 * return Documents.wantsXml(request) ? Documents.answer(200, Documents.XML, Documents.toXml("feed", null, null, page))
 *         : Documents.answer(200, Documents.JSON, Documents.toJson(page));
 * }</pre>
 * A map of more than one entry keeps its order when it is a {@link LinkedHashMap}, as a golden file needs.
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
public final class Documents {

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

    private static final ObjectMapper MAPPER = new ObjectMapper();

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
                parameters.computeIfAbsent(name, _ -> new ArrayList<>()).add(value);
            }
        }
        return parameters;
    }

    /**
     * The parameters of a request's query, decoded, each with its values in order.
     *
     * @param request the request
     * @return the values by name
     */
    public static Map<String, List<String>> query(Received request) {
        int question = request.target().indexOf('?');
        return query(question < 0 ? null : request.target().substring(question + 1));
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
     * Whether a request asks for XML: an {@code Accept} header that names xml.
     *
     * @param request the request
     * @return whether it does
     */
    public static boolean wantsXml(Received request) {
        String accept = request.header("Accept");
        return accept != null && accept.toLowerCase(Locale.ROOT).contains("xml");
    }

    /**
     * Whether a request's {@code Accept} header is absent or names Atom, XML or JSON.
     *
     * @param request the request
     * @return whether it is
     */
    public static boolean acceptable(Received request) {
        String accept = request.header("Accept");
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
     * An answer of a document, its text as UTF-8.
     *
     * @param status      the status code
     * @param contentType the content type
     * @param body        the text
     * @return the answer
     */
    public static Answer answer(int status, String contentType, String body) {
        return new Answer(status, contentType, body.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
    }
}
