package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import io.descoped.dc.core.value.ValueText;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/**
 * The values of a record's mark ({@link PageTopic}): a paging value as JSON and back, keeping its type (a number is a
 * number, a text a text), the hash of the values a listing reads, and the key of a listing or a crawl.
 */
public final class MarkValues {

    // the hex digits of a hash a mark keeps: 64 bits
    private static final int HASH_DIGITS = 16;

    private MarkValues() {
    }

    /**
     * The hash of values: each name and the text of its value, in the order of the names. The caller gives only what
     * counts, never a secret.
     *
     * @param values the values by name; a value may be {@code null}
     * @return the hash, 16 hex digits
     */
    public static String hash(Map<String, String> values) {
        StringBuilder text = new StringBuilder();
        new TreeMap<>(values).forEach((name, value) -> text.append(name).append('=')
                .append(value == null ? "\u0000" : value).append('\n'));
        return digest(text.toString());
    }

    /**
     * The key of a listing or a crawl: the hash of its parts, each on a line of its own.
     *
     * @param parts the parts: the kind first
     * @return the key, 16 hex digits
     */
    public static String key(String... parts) {
        return digest(String.join("\n", parts) + "\n");
    }

    private static String digest(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, HASH_DIGITS);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }

    /**
     * A paging value as JSON: a number as a number, a boolean as a boolean, anything else as its text.
     *
     * @param value the value, or {@code null}
     * @return the JSON
     */
    public static JsonNode json(Object value) {
        JsonNodeFactory nodes = JsonNodeFactory.instance;
        return switch (value) {
            case null -> nodes.nullNode();
            case Long number -> nodes.numberNode(number);
            case Integer number -> nodes.numberNode(number.longValue());
            case BigInteger number -> nodes.numberNode(number);
            case BigDecimal number -> nodes.numberNode(number);
            case Number number -> nodes.numberNode(new BigDecimal(number.toString()));
            case Boolean bool -> nodes.booleanNode(bool);
            default -> nodes.textNode(ValueText.of(value));
        };
    }

    /**
     * A paging value read from JSON, as {@link #json} wrote it.
     *
     * @param node the JSON, or {@code null}
     * @return the value, or {@code null}
     */
    public static Object value(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode()) {
            return null;
        }
        if (node.isIntegralNumber() && node.canConvertToLong()) {
            return node.longValue();
        }
        if (node.isNumber()) {
            return node.decimalValue();
        }
        if (node.isBoolean()) {
            return node.booleanValue();
        }
        return node.asText();
    }
}
