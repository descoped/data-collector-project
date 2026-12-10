package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.fetch.FetchInfo;

import java.util.Objects;

/**
 * A record dc writes to a topic's page topic, before the page topic numbers it and gives it the state
 * ({@link PageTopic}): its kind, the key of the listing or the crawl it is of, the fields of its kind, what the state
 * keeps of its key once it is written, and the document beside it, if any.
 *
 * <p>
 * It is never compared, so a class, not a record (whose equals would compare the document by its identity).
 */
final class PageRecord {

    private final String kind;
    private final String key;
    private final ObjectNode fields;
    private final ObjectNode summary;
    private final String documentKey;
    private final byte[] document;
    private final FetchInfo info;

    /**
     * Makes a record.
     *
     * @param kind        the record's kind ({@link RecordPosition#PAGE}, {@link RecordPosition#COMMIT})
     * @param key         the key of the listing or the crawl
     * @param fields      the fields of its kind, in the order written
     * @param summary     what the state keeps of the key once the record is written
     * @param documentKey the content key of the document beside the record, or {@code null} for none
     * @param document    the document, or {@code null} for none
     * @param info        the request of a page, or {@code null} for a record of no request
     * @throws NullPointerException if the kind, the key, the fields or the summary is {@code null}
     */
    PageRecord(String kind, String key, ObjectNode fields, ObjectNode summary, String documentKey, byte[] document,
               FetchInfo info) {
        this.kind = Objects.requireNonNull(kind, "kind");
        this.key = Objects.requireNonNull(key, "key");
        this.fields = Objects.requireNonNull(fields, "fields");
        this.summary = Objects.requireNonNull(summary, "summary");
        this.documentKey = documentKey;
        this.document = document;
        this.info = info;
    }

    String kind() {
        return kind;
    }

    String key() {
        return key;
    }

    ObjectNode fields() {
        return fields;
    }

    ObjectNode summary() {
        return summary;
    }

    String documentKey() {
        return documentKey;
    }

    byte[] document() {
        return document;
    }

    FetchInfo info() {
        return info;
    }
}
