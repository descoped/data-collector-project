package io.descoped.dc.core.engine;

import io.descoped.dc.api.fetch.FetchInfo;

/**
 * The place of a record in the stream: a record dc writes to the topic's page topic, a feed's page mark with its page
 * or a crawl's commit record, after every slot before it and before any slot after it. It holds back the slots after
 * it until it is done, so no entry after a record is published before the record is written; once done, it is written
 * when it reaches the head of the stream, or passed over when it holds no record (a page that is not kept). A record
 * that a feed or a crawl writes before it is done ({@link StreamWriter#write}) is written once, and still holds back
 * the slots after it, so what its writer tells of it comes before them.
 */
final class RecordSlot extends Slot {

    private volatile String position;
    private volatile String key;
    private volatile byte[] content;
    private volatile FetchInfo info;
    private volatile boolean written;

    RecordSlot() {
        super(null, null);
    }

    /**
     * Gives the slot its record.
     *
     * @param recordPosition its position in the page topic
     * @param contentKey     its content key
     * @param record         the record
     * @param fetchInfo      the request of a page, or {@code null} for a record of no request
     */
    void record(String recordPosition, String contentKey, byte[] record, FetchInfo fetchInfo) {
        this.position = recordPosition;
        this.key = contentKey;
        this.content = record;
        this.info = fetchInfo;
        stored();
    }

    /**
     * The record's position in the page topic.
     *
     * @return the position, or {@code null} while the slot holds no record
     */
    @Override
    String position() {
        return position;
    }

    String key() {
        return key;
    }

    byte[] content() {
        return content;
    }

    FetchInfo info() {
        return info;
    }

    boolean isWritten() {
        return written;
    }

    void written() {
        written = true;
    }
}
