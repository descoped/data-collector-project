package io.descoped.dc.server.limits;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The two bodies a client sends to {@code /admissions}, read from JSON. A refusal says what is wrong and shows nothing
 * of the body.
 */
final class AdmissionBody {

    /**
     * The longest a client may wait for a permit.
     */
    static final Duration LONGEST_WAIT = Duration.ofSeconds(60);

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CONTENT_TYPE = "content-type";

    private AdmissionBody() {
    }

    /**
     * The request a client wants to send.
     *
     * @param url    its URL
     * @param method its method
     * @param within the longest it waits
     */
    record Wanted(URI url, String method, Duration within) {

        static Wanted read(String text) {
            JsonNode body = object(text, Set.of("url", "method", "within"));
            URI url;
            try {
                url = URI.create(string(body, "url", null));
            } catch (IllegalArgumentException _) {
                throw new Unreadable("'url' is not a URL");
            }
            if (url.getHost() == null || !("http".equalsIgnoreCase(url.getScheme())
                    || "https".equalsIgnoreCase(url.getScheme()))) {
                throw new Unreadable("'url' is not an http or https URL with a host");
            }
            Duration within;
            try {
                within = Duration.parse(string(body, "within", "PT30S"));
            } catch (DateTimeParseException _) {
                throw new Unreadable("'within' is not an ISO-8601 duration");
            }
            if (!within.isPositive() || within.compareTo(LONGEST_WAIT) > 0) {
                throw new Unreadable("'within' is not longer than zero and at most " + LONGEST_WAIT);
            }
            return new Wanted(url, string(body, "method", "GET").toUpperCase(Locale.ROOT), within);
        }
    }

    /**
     * What came of an admitted request.
     *
     * @param status  the status of its response, or {@code null} when it got none
     * @param headers the headers of the response the client gives
     * @param body    the JSON document a cost line reads, or {@code null}
     */
    record Told(Integer status, Map<String, List<String>> headers, byte[] body) {

        static Told read(String text) {
            JsonNode body = object(text, Set.of("status", "headers", "body"));
            JsonNode status = body.get("status");
            if (status == null || status.isNull()) {
                if (body.size() > (status == null ? 0 : 1)) {
                    throw new Unreadable("'headers' and 'body' are of a response, which has a 'status'");
                }
                return new Told(null, Map.of(), null);
            }
            if (!status.isInt() || status.intValue() < 100 || status.intValue() > 599) {
                throw new Unreadable("'status' is not a status from 100 to 599");
            }
            Map<String, List<String>> headers = headers(body.get("headers"));
            JsonNode document = body.get("body");
            if (document == null) {
                return new Told(status.intValue(), headers, null);
            }
            // the document is the client's, not the response: it is JSON, whatever the response was
            headers.keySet().removeIf(CONTENT_TYPE::equalsIgnoreCase);
            headers.put(CONTENT_TYPE, List.of("application/json"));
            return new Told(status.intValue(), headers, document.toString().getBytes(StandardCharsets.UTF_8));
        }

        private static Map<String, List<String>> headers(JsonNode node) {
            Map<String, List<String>> headers = new LinkedHashMap<>();
            if (node == null || node.isNull()) {
                return headers;
            }
            if (!node.isObject()) {
                throw new Unreadable("'headers' is not an object");
            }
            node.properties().forEach(header -> {
                List<String> values = new ArrayList<>();
                for (JsonNode value : header.getValue().isArray() ? header.getValue() : List.of(header.getValue())) {
                    if (!value.isTextual()) {
                        throw new Unreadable("A header's value is not a string or an array of strings");
                    }
                    values.add(value.textValue());
                }
                headers.put(header.getKey(), values);
            });
            return headers;
        }
    }

    private static JsonNode object(String text, Set<String> fields) {
        JsonNode body;
        try {
            body = JSON.readTree(text == null ? "" : text);
        } catch (JsonProcessingException _) {
            // the parser's message can quote the body
            throw new Unreadable("The body is not JSON");
        }
        if (body == null || !body.isObject()) {
            throw new Unreadable("The body is not a JSON object");
        }
        for (String name : (Iterable<String>) body::fieldNames) {
            if (!fields.contains(name)) {
                throw new Unreadable("The body has a field that is none of " + String.join(", ",
                        fields.stream().sorted().toList()));
            }
        }
        return body;
    }

    private static String string(JsonNode body, String name, String otherwise) {
        JsonNode value = body.get(name);
        if (value == null && otherwise != null) {
            return otherwise;
        }
        if (value == null || !value.isTextual()) {
            throw new Unreadable("'" + name + "' is missing, or is not a string");
        }
        return value.textValue();
    }

    /**
     * A body that is not of its form.
     */
    static final class Unreadable extends RuntimeException {

        @java.io.Serial
        private static final long serialVersionUID = 1L;

        Unreadable(String message) {
            super(message);
        }
    }
}
