package io.descoped.dc.core.crawl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.util.Objects;

/**
 * What the mark of a crawl's commit record holds of the crawl, in its topic's page topic ({@code <topic>-pages}): the
 * fields {@code crawl}, the id of the crawl, {@code fingerprint}, the crawl's {@link Fingerprint}, and {@code commit},
 * the number of the commit, from 1. The record's position holds none of them: it is the position of every record of
 * the page topic, numbered, of the kind {@code commit} and the crawl's key.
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
     * The fields of the mark, in the order written.
     *
     * @return the fields
     */
    public ObjectNode fields() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put(CRAWL, crawl);
        node.put(FINGERPRINT, fingerprint);
        node.put(COMMIT, commit);
        return node;
    }

    /**
     * The crawl's fields of the mark of a record.
     *
     * @param mark the mark, as the page topic holds it, or {@code null}
     * @return the crawl's fields, or {@code null} when the mark is none, or not of a crawl's commit
     */
    public static CrawlMark of(byte[] mark) {
        if (mark == null) {
            return null;
        }
        try {
            return of(JSON.readTree(mark));
        } catch (IOException _) {
            return null;
        }
    }

    /**
     * The crawl's fields of a mark.
     *
     * @param node the mark, or {@code null}
     * @return the crawl's fields, or {@code null} when the mark is none, or not of a crawl's commit
     */
    public static CrawlMark of(JsonNode node) {
        if (node == null || !node.isObject() || !node.path(CRAWL).isTextual() || !node.path(FINGERPRINT).isTextual()
                || !node.path(COMMIT).canConvertToLong() || !node.path(COMMIT).isIntegralNumber()
                || node.get(COMMIT).longValue() < 1) {
            return null;
        }
        return new CrawlMark(node.get(CRAWL).asText(), node.get(FINGERPRINT).asText(), node.get(COMMIT).longValue());
    }
}
