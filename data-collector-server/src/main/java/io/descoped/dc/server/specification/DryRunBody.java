package io.descoped.dc.server.specification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.executor.DryRun;

import java.io.Serial;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The body of {@code POST /specifications/dry-run}, one JSON object: the text of the specification, the saved
 * response, the values of the specification's parameters, as a task gives them, and the arguments of the function
 * tried, as a call gives them.
 * <pre>
 * {
 *   "specification": "specification ... { ... }",
 *   "response": {"status": 200, "headers": {"Content-Type": "application/json"}, "body": "..."},
 *   "parameters": {"event": "fastsatt"},
 *   "arguments": {"folderId": "42", "page": "3"}
 * }
 * </pre>
 * The response's {@code status} is a whole number, 100 to 599, and 200 when it is left out; a header's value is a
 * text or a list of texts; the body is {@code body}, a text sent as UTF-8, or {@code bodyBase64}, its bytes in
 * base64, for a body that is not text (a gzip file), or neither, for an empty body. {@code parameters} may be left
 * out; a parameter's value is a text, a whole number or a boolean, which is read as its text, as a task's query
 * parameter is. {@code arguments} may be left out; they give the function's own parameters, and a feed's paging value
 * under its name, and an argument's value is a text, a number, a boolean or {@code null}. A body that is not such an
 * object is refused with a message of the dry run's own, which never shows a part of the body.
 *
 * @param specification the text of the specification
 * @param response      the saved response
 * @param parameters    the values of the specification's parameters, as text
 * @param arguments     the arguments of the function
 */
record DryRunBody(String specification, DryRun.SavedResponse response, Map<String, String> parameters,
                  Map<String, Object> arguments) {

    /**
     * The name the text of the specification is read under: the file of the origin of its diagnostics.
     */
    static final String SPECIFICATION_FILE = "specification";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SPECIFICATION = "specification";
    private static final String RESPONSE = "response";
    private static final String PARAMETERS = "parameters";
    private static final String ARGUMENTS = "arguments";
    private static final String STATUS = "status";
    private static final String HEADERS = "headers";
    private static final String BODY = "body";
    private static final String BODY_BASE64 = "bodyBase64";
    private static final Set<String> FIELDS = Set.of(SPECIFICATION, RESPONSE, PARAMETERS, ARGUMENTS);
    private static final Set<String> RESPONSE_FIELDS = Set.of(STATUS, HEADERS, BODY, BODY_BASE64);

    /**
     * A body the dry run cannot read: the message says what is wrong by the names of the fields, never by a value.
     */
    static final class Unreadable extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        Unreadable(String message) {
            super(message, null, false, false);
        }
    }

    /**
     * Reads a body.
     *
     * @param text the body
     * @return what it holds
     * @throws Unreadable when it is not the object the endpoint reads
     */
    static DryRunBody read(String text) {
        JsonNode body;
        try {
            body = MAPPER.readTree(text == null ? "" : text);
        } catch (JsonProcessingException _) {
            // the parser's message can quote the body
            throw new Unreadable("The body is not JSON");
        }
        if (body == null || !body.isObject()) {
            throw new Unreadable("The body is not a JSON object");
        }
        unknown(body, FIELDS, "the body");
        JsonNode specification = body.get(SPECIFICATION);
        if (specification == null || !specification.isTextual()) {
            throw new Unreadable("'specification' is missing, or is not a string");
        }
        return new DryRunBody(specification.textValue(), response(body.get(RESPONSE)),
                parameters(body.get(PARAMETERS)), arguments(body.get(ARGUMENTS)));
    }

    private static void unknown(JsonNode object, Set<String> known, String where) {
        for (String name : (Iterable<String>) object::fieldNames) {
            if (!known.contains(name)) {
                throw new Unreadable("The dry run accepts no field with that name in " + where + "; it accepts "
                        + String.join(", ", known.stream().sorted().toList()));
            }
        }
    }

    private static DryRun.SavedResponse response(JsonNode response) {
        if (response == null || !response.isObject()) {
            throw new Unreadable("'response' is missing, or is not an object");
        }
        unknown(response, RESPONSE_FIELDS, "'response'");
        int status = 200;
        JsonNode statusNode = response.get(STATUS);
        if (statusNode != null) {
            if (!statusNode.canConvertToInt() || !statusNode.isIntegralNumber() || statusNode.intValue() < 100
                    || statusNode.intValue() > 599) {
                throw new Unreadable("'response.status' is not a whole number from 100 to 599");
            }
            status = statusNode.intValue();
        }
        return new DryRun.SavedResponse(status, headers(response.get(HEADERS)), body(response));
    }

    private static Map<String, List<String>> headers(JsonNode headers) {
        Map<String, List<String>> map = new LinkedHashMap<>();
        if (headers == null || headers.isNull()) {
            return map;
        }
        if (!headers.isObject()) {
            throw new Unreadable("'response.headers' is not an object");
        }
        for (Map.Entry<String, JsonNode> header : headers.properties()) {
            List<String> values = new ArrayList<>();
            JsonNode value = header.getValue();
            if (value.isTextual()) {
                values.add(value.textValue());
            } else if (value.isArray()) {
                for (JsonNode element : value) {
                    if (!element.isTextual()) {
                        throw new Unreadable("A header value in 'response.headers' is not a string");
                    }
                    values.add(element.textValue());
                }
            } else {
                throw new Unreadable("A header of 'response.headers' is not a string or a list of strings");
            }
            map.put(header.getKey(), values);
        }
        return map;
    }

    private static byte[] body(JsonNode response) {
        JsonNode text = response.get(BODY);
        JsonNode base64 = response.get(BODY_BASE64);
        if (text != null && base64 != null) {
            throw new Unreadable("'response' has both 'body' and 'bodyBase64': give one");
        }
        if (text != null) {
            if (!text.isTextual()) {
                throw new Unreadable("'response.body' is not a string");
            }
            return text.textValue().getBytes(StandardCharsets.UTF_8);
        }
        if (base64 != null) {
            if (!base64.isTextual()) {
                throw new Unreadable("'response.bodyBase64' is not a string");
            }
            try {
                return Base64.getMimeDecoder().decode(base64.textValue());
            } catch (IllegalArgumentException _) {
                throw new Unreadable("'response.bodyBase64' is not base64");
            }
        }
        return new byte[0];
    }

    static Map<String, String> parameters(JsonNode parameters) {
        Map<String, String> map = new LinkedHashMap<>();
        if (parameters == null || parameters.isNull()) {
            return map;
        }
        if (!parameters.isObject()) {
            throw new Unreadable("'parameters' is not an object");
        }
        for (Map.Entry<String, JsonNode> parameter : parameters.properties()) {
            JsonNode value = parameter.getValue();
            if (value.isTextual()) {
                map.put(parameter.getKey(), value.textValue());
            } else if (value.isIntegralNumber() && value.canConvertToLong() || value.isBoolean()) {
                map.put(parameter.getKey(), value.asText());
            } else {
                throw new Unreadable("A value of 'parameters' is not a string, a whole number or a boolean");
            }
        }
        return map;
    }

    static Map<String, Object> arguments(JsonNode arguments) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (arguments == null || arguments.isNull()) {
            return map;
        }
        if (!arguments.isObject()) {
            throw new Unreadable("'arguments' is not an object");
        }
        for (Map.Entry<String, JsonNode> variable : arguments.properties()) {
            JsonNode value = variable.getValue();
            if (value.isTextual()) {
                map.put(variable.getKey(), value.textValue());
            } else if (value.isIntegralNumber() && value.canConvertToLong()) {
                map.put(variable.getKey(), value.longValue());
            } else if (value.isNumber()) {
                map.put(variable.getKey(), value.decimalValue());
            } else if (value.isBoolean()) {
                map.put(variable.getKey(), value.booleanValue());
            } else if (value.isNull()) {
                map.put(variable.getKey(), null);
            } else {
                throw new Unreadable("A value of 'arguments' is not a string, a number, a boolean or null");
            }
        }
        return map;
    }
}
