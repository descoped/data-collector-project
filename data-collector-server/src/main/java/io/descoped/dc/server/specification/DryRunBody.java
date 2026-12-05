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
 * response, and the variables of the dry run.
 * <pre>
 * {
 *   "specification": "specification ... { ... }",
 *   "response": {"status": 200, "headers": {"Content-Type": "application/json"}, "body": "..."},
 *   "variables": {"nextPage": "3"}
 * }
 * </pre>
 * The response's {@code status} is a whole number, 100 to 599, and 200 when it is left out; a header's value is a
 * text or a list of texts; the body is {@code body}, a text sent as UTF-8, or {@code bodyBase64}, its bytes in
 * base64, for a body that is not text (a gzip file), or neither, for an empty body. {@code variables} may be left out;
 * a variable's value is a text, a number, a boolean or {@code null}. A body that is not such an object is refused
 * with a message of the dry run's own, which never shows a part of the body.
 *
 * @param specification the text of the specification
 * @param response      the saved response
 * @param variables     the variables
 */
record DryRunBody(String specification, DryRun.SavedResponse response, Map<String, Object> variables) {

    /**
     * The name the text of the specification is read under: the file of the origin of its diagnostics.
     */
    static final String SPECIFICATION_FILE = "specification";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SPECIFICATION = "specification";
    private static final String RESPONSE = "response";
    private static final String VARIABLES = "variables";
    private static final String STATUS = "status";
    private static final String HEADERS = "headers";
    private static final String BODY = "body";
    private static final String BODY_BASE64 = "bodyBase64";
    private static final Set<String> FIELDS = Set.of(SPECIFICATION, RESPONSE, VARIABLES);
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
        } catch (JsonProcessingException e) {
            // the parser's message can quote the body
            throw new Unreadable("The body is not JSON");
        }
        if (body == null || !body.isObject()) {
            throw new Unreadable("The body is not a JSON object");
        }
        unknown(body, FIELDS, "the body");
        JsonNode specification = body.get(SPECIFICATION);
        if (specification == null || !specification.isTextual()) {
            throw new Unreadable("'specification' is missing, or is not a text");
        }
        return new DryRunBody(specification.textValue(), response(body.get(RESPONSE)), variables(body.get(VARIABLES)));
    }

    private static void unknown(JsonNode object, Set<String> known, String where) {
        for (String name : (Iterable<String>) object::fieldNames) {
            if (!known.contains(name)) {
                throw new Unreadable("The dry run reads no field of that name in " + where + "; it reads "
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
                        throw new Unreadable("A value of a header of 'response.headers' is not a text");
                    }
                    values.add(element.textValue());
                }
            } else {
                throw new Unreadable("A header of 'response.headers' is not a text or a list of texts");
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
                throw new Unreadable("'response.body' is not a text");
            }
            return text.textValue().getBytes(StandardCharsets.UTF_8);
        }
        if (base64 != null) {
            if (!base64.isTextual()) {
                throw new Unreadable("'response.bodyBase64' is not a text");
            }
            try {
                return Base64.getMimeDecoder().decode(base64.textValue());
            } catch (IllegalArgumentException e) {
                throw new Unreadable("'response.bodyBase64' is not base64");
            }
        }
        return new byte[0];
    }

    private static Map<String, Object> variables(JsonNode variables) {
        Map<String, Object> map = new LinkedHashMap<>();
        if (variables == null || variables.isNull()) {
            return map;
        }
        if (!variables.isObject()) {
            throw new Unreadable("'variables' is not an object");
        }
        for (Map.Entry<String, JsonNode> variable : variables.properties()) {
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
                throw new Unreadable("A variable of 'variables' is not a text, a number, a boolean or null");
            }
        }
        return map;
    }
}
