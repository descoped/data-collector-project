package io.descoped.dc.core.engine;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Objects;

/**
 * The position of a record of a topic's page topic ({@code <topic>-pages}) in layout {@value #LAYOUT}: a JSON object
 * with, in this order, {@code layout}, {@code n}, the record's number in the page topic from 1, one more than the
 * record before it and never used again, {@code kind}, what the record is, and {@code key}, whose record it is (16 hex
 * digits). No value of the source or of the text is in a position: what a record holds is in its content
 * ({@link PageTopic}). The number makes every position of the page topic unique.
 *
 * @param n    the record's number, from 1
 * @param kind the record's kind
 * @param key  the key of the listing or the crawl the record is of
 */
public record RecordPosition(long n, String kind, String key) {

    /**
     * The layout of the page topic that this form is of.
     */
    public static final int LAYOUT = 1;

    /**
     * The start of a pass of a listing, before its first entry.
     */
    public static final String PASS = "pass";

    /**
     * A feed's page: the record of a complete page, with the page as the source sent it.
     */
    public static final String PAGE = "page";

    /**
     * The end of a pass of a listing, after its last entry.
     */
    public static final String END = "end";

    /**
     * A crawl's commit.
     */
    public static final String COMMIT = "commit";

    /**
     * A walk's commit: the batch before it, and the parts of the walk's state it changed.
     */
    public static final String WALK = "walk";

    /**
     * A walk's checkpoint: every part of its state, in one record or more.
     */
    public static final String CHECKPOINT = "checkpoint";

    /**
     * A journey by requests: a request of it done, its hand-over, or the end of its pass.
     */
    public static final String JOURNEY = "journey";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String LAYOUT_FIELD = "layout";
    private static final String N = "n";
    private static final String KIND = "kind";
    private static final String KEY = "key";

    /**
     * Checks the position.
     *
     * @param n    the record's number
     * @param kind its kind
     * @param key  its key
     * @throws NullPointerException     if the kind or the key is {@code null}
     * @throws IllegalArgumentException if the number is below 1
     */
    public RecordPosition {
        Objects.requireNonNull(kind, KIND);
        Objects.requireNonNull(key, KEY);
        if (n < 1) {
            throw new IllegalArgumentException("A record of the page topic is numbered from 1");
        }
    }

    /**
     * The position as the page topic holds it.
     *
     * @return the position
     */
    public String position() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put(LAYOUT_FIELD, LAYOUT);
        node.put(N, n);
        node.put(KIND, kind);
        node.put(KEY, key);
        try {
            return JSON.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A record position is plain JSON", e);
        }
    }

    /**
     * The position of a record of layout {@value #LAYOUT}.
     *
     * @param position the position, or {@code null}
     * @return the record's position, or {@code null} when the position is none, or not of this layout: a page topic
     * that another layout of dc wrote
     */
    public static RecordPosition parse(String position) {
        if (position == null || !position.startsWith("{")) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(position);
            if (!node.isObject() || !node.path(LAYOUT_FIELD).isIntegralNumber()
                    || node.get(LAYOUT_FIELD).intValue() != LAYOUT || !node.path(N).isIntegralNumber()
                    || !node.path(N).canConvertToLong() || node.get(N).longValue() < 1
                    || !node.path(KIND).isTextual() || !node.path(KEY).isTextual()) {
                return null;
            }
            return new RecordPosition(node.get(N).longValue(), node.get(KIND).asText(), node.get(KEY).asText());
        } catch (JsonProcessingException _) {
            return null;
        }
    }
}
