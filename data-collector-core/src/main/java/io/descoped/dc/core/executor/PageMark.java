package io.descoped.dc.core.executor;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.core.el.ValueText;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

/**
 * Where a feed is when one of its pages is complete: the position of the page's document in the topic's page topic
 * ({@code <topic>-pages}), from which a later run of the same feed with the same values resumes.
 * <p>
 * The position is a JSON object, its fields in this order: {@code feed}, the id of the feed; {@code values}, a hash of
 * the values the feed's request reads besides its paging value (so the same feed for another folder, or for another
 * job, is another feed); {@code page}, the paging value of the page; and {@code next}, the paging value of the page
 * after it, or {@code null} when the feed ended at this page. A paging value keeps its type: a number is a number, a
 * text a text. A later run starts the feed from {@code next}, or, when the feed ended at the page, from the page
 * itself, which an earlier run then committed.
 * <p>
 * Exactly these count in {@code values}, read from the texts of the feed's URL and of its own headers: each variable
 * they read, by its name and its text, or as unset; and each key of {@code ENV} they read, by its key and its value
 * ({@code ENV[name]} and a method of {@code ENV} read every key). Left out are the paging value; a header whose name
 * is secret, with all it reads; and a variable or a key whose name is secret
 * ({@link io.descoped.dc.api.security.Masking#isSecret}, which holds for every header a login gives). So no digest of
 * a secret is written to the stream, and a new key or token does not start the feed over. The specification's and
 * the worker's headers do not count.
 *
 * @param feed   the id of the feed
 * @param values the hash of the values the feed's request reads besides its paging value
 * @param page   the paging value of the page
 * @param next   the paging value of the page after it, or {@code null} when the feed ended at this page
 */
public record PageMark(String feed, String values, Object page, Object next) {

    private static final ObjectMapper JSON = new ObjectMapper()
            .enable(DeserializationFeature.USE_LONG_FOR_INTS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
    private static final String FEED = "feed";
    private static final String VALUES = "values";
    private static final String PAGE = "page";
    private static final String NEXT = "next";
    // the hex digits of the hash that a mark keeps: 64 bits
    private static final int HASH_DIGITS = 16;

    /**
     * The hash of the values a feed's request reads besides its paging value: each name and the text of its value, in
     * the order of the names. The caller gives only what counts (see the class), never a secret.
     *
     * @param values the values by name; a value may be {@code null}
     * @return the hash, 16 hex digits
     */
    public static String hash(Map<String, String> values) {
        StringBuilder text = new StringBuilder();
        new TreeMap<>(values).forEach((name, value) -> text.append(name).append('=')
                .append(value == null ? "\u0000" : value).append('\n'));
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, HASH_DIGITS);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }

    /**
     * The mark as a position of the page topic.
     *
     * @return the position
     */
    public String position() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put(FEED, feed);
        node.put(VALUES, values);
        node.set(PAGE, json(page));
        node.set(NEXT, json(next));
        try {
            return JSON.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A page mark is plain JSON", e);
        }
    }

    /**
     * The value a later run of the feed starts from: the next page's, or the page's own when the feed ended at it.
     *
     * @return the paging value
     */
    public Object resume() {
        return next != null ? next : page;
    }

    /**
     * Whether a later run starts from the page itself, which an earlier run completed and kept.
     *
     * @return {@code true} when the feed ended at the page
     */
    public boolean resumesAtItsPage() {
        return next == null;
    }

    /**
     * The mark a position of the page topic is.
     *
     * @param position the position, or {@code null}
     * @return the mark, or {@code null} when the position is none
     */
    public static PageMark parse(String position) {
        if (position == null || !position.startsWith("{")) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(position);
            if (!node.isObject() || !node.path(FEED).isTextual() || !node.path(VALUES).isTextual()
                    || !isScalar(node.path(PAGE)) || node.path(PAGE).isNull() || !isScalar(node.path(NEXT))) {
                return null;
            }
            return new PageMark(node.get(FEED).asText(), node.get(VALUES).asText(), value(node.get(PAGE)),
                    value(node.get(NEXT)));
        } catch (JsonProcessingException e) {
            return null;
        }
    }

    private static boolean isScalar(JsonNode node) {
        return node.isValueNode() && !node.isMissingNode();
    }

    private static JsonNode json(Object value) {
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

    private static Object value(JsonNode node) {
        if (node.isNull()) {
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
