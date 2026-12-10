package io.descoped.dc.core.engine;

import io.descoped.dc.api.fetch.FetchInfo;

import java.util.concurrent.atomic.AtomicReference;

/**
 * The place of a record in the stream: a record dc writes to the topic's page topic, a feed's page mark with its page
 * or a crawl's commit record, after every slot before it and before any slot after it. It holds back the slots after
 * it until it is done, so no entry after a record is published before the record is written; once done, it is written
 * when it reaches the head of the stream, or passed over when it holds no record (a page that is not kept). A record
 * that a feed or a crawl writes before it is done ({@link StreamWriter#write}) is written once, and still holds back
 * the slots after it, so what its writer tells of it comes before them.
 */
final class RecordSlot extends Slot {

    // the record, given whole in one write so a reader sees all of it or none of it; never compared, so a class, not
    // a record (whose equals would compare the array by its identity)
    private static final class Held {
        final String position;
        final String key;
        final byte[] content;
        final FetchInfo info;

        Held(String position, String key, byte[] content, FetchInfo info) {
            this.position = position;
            this.key = key;
            this.content = content;
            this.info = info;
        }
    }

    private final AtomicReference<Held> held = new AtomicReference<>();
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
        held.set(new Held(recordPosition, contentKey, record, fetchInfo));
        stored();
    }

    /**
     * The record's position in the page topic.
     *
     * @return the position, or {@code null} while the slot holds no record
     */
    @Override
    String position() {
        Held at = held.get();
        return at == null ? null : at.position;
    }

    String key() {
        return held.get().key;
    }

    byte[] content() {
        return held.get().content;
    }

    FetchInfo info() {
        return held.get().info;
    }

    boolean isWritten() {
        return written;
    }

    void written() {
        written = true;
    }
}
