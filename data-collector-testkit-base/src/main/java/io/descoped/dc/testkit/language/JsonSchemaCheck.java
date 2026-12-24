package io.descoped.dc.testkit.language;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A small checker of JSON Schema 2020-12, for the tests: it checks a document against a schema that uses only the
 * keywords below, and refuses a schema with any other keyword, so that a schema can never lean on a rule this checker
 * does not hold. dc's documents of the language are checked with it against {@code docs/language/feature.schema.json}.
 *
 * <p>The keywords: {@code type} (one or a list), {@code enum}, {@code const}, {@code properties}, {@code required},
 * {@code additionalProperties} ({@code false} or a schema), {@code items}, {@code minItems}, {@code uniqueItems},
 * {@code pattern}, {@code minLength}, {@code minimum}, {@code allOf}, {@code oneOf}, {@code not}, {@code if} with
 * {@code then} and {@code else}, and {@code $ref} to {@code #/$defs/<name>}. {@code $schema}, {@code $defs},
 * {@code title} and {@code description} are read and hold no rule.
 */
public final class JsonSchemaCheck {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Set<String> KNOWN = Set.of("$schema", "$defs", "$ref", "title", "description", "type", "enum",
            "const", "properties", "required", "additionalProperties", "items", "minItems", "uniqueItems", "pattern",
            "minLength", "minimum", "allOf", "oneOf", "not", "if", "then", "else");

    private final JsonNode root;

    private JsonSchemaCheck(JsonNode root) {
        this.root = root;
    }

    /**
     * A checker of a schema.
     *
     * @param schema the text of the schema
     * @return the checker
     * @throws IllegalArgumentException if the text is not JSON, or the schema uses a keyword this checker does not
     *                                  hold, or a {@code $ref} it cannot follow
     */
    public static JsonSchemaCheck of(String schema) {
        JsonSchemaCheck check = new JsonSchemaCheck(read(schema));
        check.known(check.root, "#");
        return check;
    }

    /**
     * What is wrong with a document.
     *
     * @param document the text of the document
     * @return each rule of the schema the document breaks, with where; empty when it breaks none
     * @throws IllegalArgumentException if the text is not JSON
     */
    public List<String> errors(String document) {
        List<String> errors = new ArrayList<>();
        check(root, read(document), "$", errors);
        return errors;
    }

    private static JsonNode read(String text) {
        try {
            return MAPPER.readTree(text);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("not JSON: " + e.getOriginalMessage(), e);
        }
    }

    // every keyword of the schema, and of each schema in it, is one this checker holds, and every $ref is followed
    private void known(JsonNode schema, String at) {
        if (schema.isBoolean()) {
            return;
        }
        if (!schema.isObject()) {
            throw new IllegalArgumentException("a schema is an object or a boolean: " + at);
        }
        for (Iterator<Map.Entry<String, JsonNode>> members = schema.properties().iterator(); members.hasNext(); ) {
            Map.Entry<String, JsonNode> member = members.next();
            String keyword = member.getKey();
            JsonNode value = member.getValue();
            if (!KNOWN.contains(keyword)) {
                throw new IllegalArgumentException("the keyword " + keyword + " is not one this checker supports: "
                        + at);
            }
            switch (keyword) {
                case "$defs", "properties" -> value.properties().forEach(entry -> known(entry.getValue(),
                        at + "/" + keyword + "/" + entry.getKey()));
                case "additionalProperties", "items", "not", "if", "then", "else" -> known(value, at + "/" + keyword);
                case "allOf", "oneOf" -> {
                    for (int i = 0; i < value.size(); i++) {
                        known(value.get(i), at + "/" + keyword + "/" + i);
                    }
                }
                case "$ref" -> referenced(value.asText(), at);
                default -> {
                    // a keyword whose value is no schema
                }
            }
        }
    }

    private JsonNode referenced(String ref, String at) {
        if (!ref.startsWith("#/$defs/")) {
            throw new IllegalArgumentException("a $ref this checker follows is #/$defs/<name>: " + ref + " at " + at);
        }
        JsonNode target = root.path("$defs").path(ref.substring("#/$defs/".length()));
        if (target.isMissingNode()) {
            throw new IllegalArgumentException("the $ref " + ref + " resolves to nothing: " + at);
        }
        return target;
    }

    private void check(JsonNode schema, JsonNode value, String at, List<String> errors) {
        if (schema.isBoolean()) {
            if (!schema.asBoolean()) {
                errors.add(at + ": nothing is allowed here");
            }
            return;
        }
        if (schema.has("$ref")) {
            check(referenced(schema.get("$ref").asText(), at), value, at, errors);
        }
        if (schema.has("type") && !typed(schema.get("type"), value)) {
            errors.add(at + ": is not of the type " + schema.get("type"));
            return;
        }
        if (schema.has("enum") && !contains(schema.get("enum"), value)) {
            errors.add(at + ": is not one of " + schema.get("enum"));
        }
        if (schema.has("const") && !schema.get("const").equals(value)) {
            errors.add(at + ": is not " + schema.get("const"));
        }
        if (value.isObject()) {
            object(schema, value, at, errors);
        }
        if (value.isArray()) {
            array(schema, value, at, errors);
        }
        if (value.isTextual()) {
            text(schema, value.asText(), at, errors);
        }
        if (value.isNumber() && schema.has("minimum") && value.decimalValue().compareTo(
                schema.get("minimum").decimalValue()) < 0) {
            errors.add(at + ": is less than " + schema.get("minimum"));
        }
        combined(schema, value, at, errors);
    }

    private void object(JsonNode schema, JsonNode value, String at, List<String> errors) {
        if (schema.has("required")) {
            for (JsonNode name : schema.get("required")) {
                if (!value.has(name.asText())) {
                    errors.add(at + ": lacks " + name.asText());
                }
            }
        }
        JsonNode properties = schema.path("properties");
        for (Iterator<Map.Entry<String, JsonNode>> members = value.properties().iterator(); members.hasNext(); ) {
            Map.Entry<String, JsonNode> member = members.next();
            String where = at + "." + member.getKey();
            if (properties.has(member.getKey())) {
                check(properties.get(member.getKey()), member.getValue(), where, errors);
            } else if (schema.has("additionalProperties")) {
                check(schema.get("additionalProperties"), member.getValue(), where, errors);
            }
        }
    }

    private void array(JsonNode schema, JsonNode value, String at, List<String> errors) {
        if (schema.has("minItems") && value.size() < schema.get("minItems").asInt()) {
            errors.add(at + ": has fewer than " + schema.get("minItems") + " items");
        }
        if (schema.path("uniqueItems").asBoolean(false)) {
            Set<JsonNode> seen = new HashSet<>();
            for (JsonNode item : value) {
                if (!seen.add(item)) {
                    errors.add(at + ": contains " + item + " twice");
                }
            }
        }
        if (schema.has("items")) {
            for (int i = 0; i < value.size(); i++) {
                check(schema.get("items"), value.get(i), at + "[" + i + "]", errors);
            }
        }
    }

    private static void text(JsonNode schema, String text, String at, List<String> errors) {
        if (schema.has("minLength") && text.codePointCount(0, text.length()) < schema.get("minLength").asInt()) {
            errors.add(at + ": is shorter than " + schema.get("minLength"));
        }
        if (schema.has("pattern") && !Pattern.compile(schema.get("pattern").asText()).matcher(text).find()) {
            errors.add(at + ": does not match " + schema.get("pattern").asText());
        }
    }

    private void combined(JsonNode schema, JsonNode value, String at, List<String> errors) {
        if (schema.has("allOf")) {
            schema.get("allOf").forEach(part -> check(part, value, at, errors));
        }
        if (schema.has("oneOf")) {
            int matches = 0;
            for (JsonNode part : schema.get("oneOf")) {
                if (passes(part, value, at)) {
                    matches++;
                }
            }
            if (matches != 1) {
                errors.add(at + ": matches " + matches + " of the schemas of oneOf, not one");
            }
        }
        if (schema.has("not") && passes(schema.get("not"), value, at)) {
            errors.add(at + ": matches the schema of not");
        }
        if (schema.has("if")) {
            if (passes(schema.get("if"), value, at)) {
                if (schema.has("then")) {
                    check(schema.get("then"), value, at, errors);
                }
            } else if (schema.has("else")) {
                check(schema.get("else"), value, at, errors);
            }
        }
    }

    private boolean passes(JsonNode schema, JsonNode value, String at) {
        List<String> errors = new ArrayList<>();
        check(schema, value, at, errors);
        return errors.isEmpty();
    }

    private static boolean typed(JsonNode type, JsonNode value) {
        if (type.isArray()) {
            for (JsonNode one : type) {
                if (typed(one, value)) {
                    return true;
                }
            }
            return false;
        }
        return switch (type.asText()) {
            case "object" -> value.isObject();
            case "array" -> value.isArray();
            case "string" -> value.isTextual();
            case "integer" -> value.isIntegralNumber();
            case "number" -> value.isNumber();
            case "boolean" -> value.isBoolean();
            case "null" -> value.isNull();
            default -> throw new IllegalArgumentException("not a type of JSON Schema: " + type);
        };
    }

    private static boolean contains(JsonNode list, JsonNode value) {
        for (JsonNode one : list) {
            if (one.equals(value)) {
                return true;
            }
        }
        return false;
    }
}
