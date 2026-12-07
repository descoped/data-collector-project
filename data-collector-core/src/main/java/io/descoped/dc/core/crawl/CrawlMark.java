package io.descoped.dc.core.crawl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Objects;

/**
 * The position of a commit record of a crawl in its topic's page topic ({@code <topic>-pages}): a JSON object with,
 * in this order, {@code crawl}, the id of the crawl, {@code fingerprint}, the crawl's {@link Fingerprint}, and
 * {@code commit}, the number of the commit, from 1. A feed's page mark has a {@code feed} and no {@code crawl}, so a
 * feed and a crawl never take the other's mark for their own.
 *
 * @param crawl       the id of the crawl
 * @param fingerprint the crawl's fingerprint
 * @param commit      the number of the commit, from 1
 */
public record CrawlMark(String crawl, String fingerprint, long commit) {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CRAWL = "crawl";
    private static final String FINGERPRINT = "fingerprint";
    private static final String COMMIT = "commit";

    /**
     * Checks the mark.
     *
     * @param crawl       the id of the crawl
     * @param fingerprint the fingerprint
     * @param commit      the number of the commit
     * @throws NullPointerException     if the id or the fingerprint is {@code null}
     * @throws IllegalArgumentException if the commit is below 1
     */
    public CrawlMark {
        Objects.requireNonNull(crawl, CRAWL);
        Objects.requireNonNull(fingerprint, FINGERPRINT);
        if (commit < 1) {
            throw new IllegalArgumentException("A commit of a crawl is numbered from 1");
        }
    }

    /**
     * The mark as a position of the page topic.
     *
     * @return the position
     */
    public String position() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put(CRAWL, crawl);
        node.put(FINGERPRINT, fingerprint);
        node.put(COMMIT, commit);
        try {
            return JSON.writeValueAsString(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A crawl mark is plain JSON", e);
        }
    }

    /**
     * The mark a position of a page topic is.
     *
     * @param position the position, or {@code null}
     * @return the mark, or {@code null} when the position is none, or not a crawl's
     */
    public static CrawlMark parse(String position) {
        if (position == null || !position.startsWith("{")) {
            return null;
        }
        try {
            JsonNode node = JSON.readTree(position);
            if (!node.isObject() || !node.path(CRAWL).isTextual() || !node.path(FINGERPRINT).isTextual()
                    || !node.path(COMMIT).canConvertToLong() || !node.path(COMMIT).isIntegralNumber()
                    || node.get(COMMIT).longValue() < 1) {
                return null;
            }
            return new CrawlMark(node.get(CRAWL).asText(), node.get(FINGERPRINT).asText(), node.get(COMMIT).longValue());
        } catch (JsonProcessingException _) {
            return null;
        }
    }
}
