package io.descoped.dc.core.crawl;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.Objects;

/**
 * What became of one entry of a crawl, as dc's own record of it: the content key {@code crawl} of every message of a
 * crawl's topic, written before the document the entry stores, if any. A JSON object of rule 1 of a crawl's records,
 * its fields in this order: {@code rule}, {@code url} (the canonical URL requested), {@code found}, {@code depth},
 * {@code lastmod} when its sitemap gave one, {@code from} of a link (the position of the page whose link it is),
 * {@code outcome}, {@code status} when the entry had an answer, {@code kind} of a document read, {@code code} of a
 * redirect not followed or a body refused, {@code "robots":"overridden"} when the override let it through or lifted a
 * directive of the page; of an entry that is {@code unchanged}, {@code document}, the {@code topic} and the
 * {@code position} that hold it, and its {@code etag} and {@code last-modified} when it has them, its {@code sha-256}
 * and, when it was redirected, its {@code final-url}; of a {@code stored} or {@code unchanged} entry of a crawl with
 * {@code revisit after}, {@code requested}, the start of the crawl that last asked for it; and {@code links} of a page
 * whose links the crawl read: {@code total}, how many, and
 * {@code listed}, the first {@value Links#MOST_LISTED}, each its {@code url} (none when it is no URL of a crawl) and
 * its {@code fate}.
 *
 * @param entry      the entry
 * @param outcome    what became of it
 * @param status     the status of its answer, or {@code null} when it had none
 * @param kind       the kind of its document ({@code DocumentKind}), or {@code null} when none was read
 * @param code       the code of a redirect that was not followed, or of a body refused, or {@code null}
 * @param overridden whether the override lifted a {@code noindex} or {@code nofollow} of the page
 * @param links      the page's links, or {@code null} when they were not read
 * @param kept       of an entry that is unchanged, where its document is, or {@code null}
 * @param requested  when the entry was last asked for, as the crawls with {@code revisit after} keep it, or
 *                   {@code null}
 */
public record CrawlRecord(CrawlEntry entry, Outcome outcome, Integer status, String kind, String code,
                          boolean overridden, Links links, Kept kept, String requested) {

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
         * Its document is the one an earlier crawl stored, which a recrawl does not store again: the source said so
         * ({@code 304}), gave the same bytes, or was not asked ({@code revisit after}).
         */
        UNCHANGED("unchanged"),
        /**
         * Its document is of a kind the crawl does not keep: fetched, and not stored.
         */
        NOT_KEPT("not-kept"),
        /**
         * Its page says {@code noindex}, in a robots meta element or an {@code X-Robots-Tag}: fetched, and not stored;
         * its links are read all the same.
         */
        NOINDEX("noindex"),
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
         * The {@code robots.txt} of this run disallows its URL, which an earlier run put in the frontier under its own
         * {@code robots.txt}: nothing was asked, as for a redirect to the same URL.
         */
        DISALLOWED("disallowed"),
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
     * Where the document of an unchanged entry is, and what the source said of it, which the next recrawl asks with.
     * The document's position is the entry's own.
     *
     * @param topic        the topic whose message at the entry's position holds the document
     * @param etag         its {@code ETag}, or {@code null}
     * @param lastModified its {@code Last-Modified}, or {@code null}
     * @param sha256       its SHA-256, in hex
     * @param finalUrl     the canonical URL it was redirected to, or {@code null} when it was not
     */
    public record Kept(String topic, String etag, String lastModified, String sha256, String finalUrl) {

        /**
         * Checks it.
         *
         * @param topic        the topic
         * @param etag         the {@code ETag}, or {@code null}
         * @param lastModified the {@code Last-Modified}, or {@code null}
         * @param sha256       the SHA-256
         * @param finalUrl     the final URL, or {@code null}
         * @throws NullPointerException if the topic or the SHA-256 is {@code null}
         */
        public Kept {
            Objects.requireNonNull(topic, "topic");
            Objects.requireNonNull(sha256, "sha256");
        }
    }

    /**
     * Checks the record.
     *
     * @param entry      the entry
     * @param outcome    the outcome
     * @param status     the status, or {@code null}
     * @param kind       the kind, or {@code null}
     * @param code       the code, or {@code null}
     * @param overridden whether the override lifted a directive of the page
     * @param links      the page's links, or {@code null}
     * @param kept       where an unchanged document is, or {@code null}
     * @param requested  when the entry was last asked for, or {@code null}
     * @throws NullPointerException if the entry or the outcome is {@code null}
     */
    public CrawlRecord {
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(outcome, "outcome");
    }

    /**
     * The record of an entry whose page's links were not read, and whose directives were not lifted.
     *
     * @param entry   the entry
     * @param outcome the outcome
     * @param status  the status, or {@code null}
     * @param kind    the kind, or {@code null}
     * @param code    the code, or {@code null}
     */
    public CrawlRecord(CrawlEntry entry, Outcome outcome, Integer status, String kind, String code) {
        this(entry, outcome, status, kind, code, false, null, null, null);
    }

    /**
     * The record with a page's links.
     *
     * @param read the links
     * @return the record
     */
    public CrawlRecord withLinks(Links read) {
        return new CrawlRecord(entry, outcome, status, kind, code, overridden, read, kept, requested);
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
        if (entry.from() != null) {
            node.put("from", entry.from());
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
        if (entry.overridden() || overridden) {
            node.put("robots", "overridden");
        }
        if (kept != null) {
            ObjectNode document = node.putObject("document");
            document.put("topic", kept.topic());
            document.put("position", entry.position());
            if (kept.etag() != null) {
                node.put("etag", kept.etag());
            }
            if (kept.lastModified() != null) {
                node.put("last-modified", kept.lastModified());
            }
            node.put("sha-256", kept.sha256());
            if (kept.finalUrl() != null) {
                node.put("final-url", kept.finalUrl());
            }
        }
        if (requested != null) {
            node.put("requested", requested);
        }
        if (links != null) {
            ObjectNode written = node.putObject("links");
            written.put("total", links.total());
            ArrayNode listed = written.putArray("listed");
            for (Links.Link link : links.listed()) {
                ObjectNode one = listed.addObject();
                if (link.url() != null) {
                    one.put("url", link.url());
                }
                one.put("fate", link.fate().label());
            }
        }
        try {
            return JSON.writeValueAsBytes(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A crawl's record is plain JSON", e);
        }
    }
}
