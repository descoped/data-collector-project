package io.descoped.dc.server.specification;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.Map;
import java.util.Set;

/**
 * The body of {@code POST /specifications/probe}, one JSON object: the text of the specification, the values of the
 * specification's parameters, as a task gives them, and the arguments of the function probed, as a call gives them,
 * each read as a dry run's body reads them ({@link DryRunBody}).
 * <pre>
 * {
 *   "specification": "specification ... { ... }",
 *   "parameters": {"since": "2026-11-01T00:00:00Z"},
 *   "arguments": {"page": 3}
 * }
 * </pre>
 * {@code specification} is required. A field of another name is refused.
 *
 * @param specification the text of the specification
 * @param parameters    the values of the specification's parameters, as text, by name
 * @param arguments     the arguments of the function, by name
 */
record ProbeBody(String specification, Map<String, String> parameters, Map<String, Object> arguments) {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SPECIFICATION = "specification";
    private static final String PARAMETERS = "parameters";
    private static final String ARGUMENTS = "arguments";
    private static final Set<String> FIELDS = Set.of(SPECIFICATION, PARAMETERS, ARGUMENTS);

    /**
     * Reads the body.
     *
     * @param text the body
     * @return the body, read
     * @throws DryRunBody.Unreadable when the body is not as above; the message says what is wrong, without the body
     */
    static ProbeBody read(String text) {
        JsonNode body;
        try {
            body = MAPPER.readTree(text == null ? "" : text);
        } catch (JsonProcessingException _) {
            // the parser's message can quote the body
            throw new DryRunBody.Unreadable("The body is not JSON");
        }
        if (body == null || !body.isObject()) {
            throw new DryRunBody.Unreadable("The body is not a JSON object");
        }
        for (String name : (Iterable<String>) body::fieldNames) {
            if (!FIELDS.contains(name)) {
                throw new DryRunBody.Unreadable("The probe accepts no field with that name in the body; it accepts "
                        + String.join(", ", FIELDS.stream().sorted().toList()));
            }
        }
        JsonNode specification = body.get(SPECIFICATION);
        if (specification == null || !specification.isTextual()) {
            throw new DryRunBody.Unreadable("'specification' is missing, or is not a string");
        }
        return new ProbeBody(specification.textValue(), DryRunBody.parameters(body.get(PARAMETERS)),
                DryRunBody.arguments(body.get(ARGUMENTS)));
    }
}
