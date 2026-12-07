package io.descoped.dc.core.crawl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Objects;

/**
 * What became of one entry of a crawl, as dc's own record of it: the content key {@code crawl} of every message of a
 * crawl's topic, written before the document the entry stores, if any. A JSON object of rule 1 of a crawl's records,
 * its fields in this order: {@code rule}, {@code url} (the canonical URL requested), {@code found}, {@code depth},
 * {@code lastmod} when its sitemap gave one, {@code outcome}, {@code status} when the entry had an answer,
 * {@code kind} of a document read, {@code code} of a redirect not followed or a body refused, and
 * {@code "robots":"overridden"} when the override let it through.
 *
 * @param entry   the entry
 * @param outcome what became of it
 * @param status  the status of its answer, or {@code null} when it had none
 * @param kind    the kind of its document ({@code DocumentKind}), or {@code null} when none was read
 * @param code    the code of a redirect that was not followed, or of a body refused, or {@code null}
 */
public record CrawlRecord(CrawlEntry entry, Outcome outcome, Integer status, String kind, String code) {

    private static final ObjectMapper JSON = new ObjectMapper();

    /**
     * What became of an entry.
     */
    public enum Outcome {
        /**
         * Its document is stored, under the content key {@code document}.
         */
        STORED("stored"),
        /**
         * Its document is of a kind the crawl does not keep: fetched, and not stored.
         */
        NOT_KEPT("not-kept"),
        /**
         * Answered 404 or 410.
         */
        GONE("gone"),
        /**
         * Answered another 4xx, a 1xx, or a 3xx that dc does not follow.
         */
        REFUSED("refused"),
        /**
         * No answer, a 5xx or a 429, after the request's attempts and the limiter's waits.
         */
        FAILED("failed"),
        /**
         * A body larger than the most dc reads ({@code response.too-large}).
         */
        TOO_LARGE("too-large"),
        /**
         * A redirect that was not followed ({@code code}): out of the scope, a loop, too many, from https to http, a
         * {@code Location} that is not a URL, or an address dc must not reach.
         */
        REDIRECT("redirect");

        private final String label;

        Outcome(String label) {
            this.label = label;
        }

        /**
         * The word the record writes.
         *
         * @return the word
         */
        public String label() {
            return label;
        }
    }

    /**
     * Checks the record.
     *
     * @param entry   the entry
     * @param outcome the outcome
     * @param status  the status, or {@code null}
     * @param kind    the kind, or {@code null}
     * @param code    the code, or {@code null}
     * @throws NullPointerException if the entry or the outcome is {@code null}
     */
    public CrawlRecord {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(outcome, "outcome");
    }

    /**
     * The record as the stream keeps it.
     *
     * @return JSON, in UTF-8
     */
    public byte[] json() {
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("rule", CanonicalUrl.RULE);
        node.put("url", entry.url());
        node.put("found", entry.found().label());
        node.put("depth", entry.depth());
        if (entry.lastmod() != null) {
            node.put("lastmod", entry.lastmod());
        }
        node.put("outcome", outcome.label());
        if (status != null) {
            node.put("status", status);
        }
        if (kind != null) {
            node.put("kind", kind);
        }
        if (code != null) {
            node.put("code", code);
        }
        if (entry.overridden()) {
            node.put("robots", "overridden");
        }
        try {
            return JSON.writeValueAsBytes(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A crawl's record is plain JSON", e);
        }
    }
}
