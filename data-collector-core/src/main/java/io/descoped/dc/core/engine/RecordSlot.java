package io.descoped.dc.core.engine;

import java.util.concurrent.atomic.AtomicReference;

/**
 * The place of a record in the stream: a record dc writes to the topic's page topic ({@link PageRecord}), a feed's
 * page or a crawl's commit, after every slot before it and before any slot after it. It holds back the slots after
 * it until it is done, so no entry after a record is published before the record is written; once done, it is written
 * when it reaches the head of the stream, or passed over when it holds no record (a page that is not kept). A record
 * that a feed or a crawl writes before it is done ({@link StreamWriter#write}) is written once, and still holds back
 * the slots after it, so what its writer tells of it comes before them.
 */
public final class RecordSlot extends Slot {

    // the record, given whole in one write so a reader sees all of it or none of it
    private final AtomicReference<PageRecord> held = new AtomicReference<>();
    private final AtomicReference<RecordPosition> written = new AtomicReference<>();

    RecordSlot() {
        super(null, null);
    }

    /**
     * Gives the slot its record.
     *
     * @param pageRecord the record
     */
    void fill(PageRecord pageRecord) {
        held.set(pageRecord);
        stored();
    }

    /**
     * The record's position in the page topic, once it is written.
     *
     * @return the position, or {@code null} while the record is not written
     */
    @Override
    public String position() {
        RecordPosition at = written.get();
        return at == null ? null : at.position();
    }

    PageRecord pageRecord() {
        return held.get();
    }

    boolean isWritten() {
        return written.get() != null;
    }

    void written(RecordPosition position) {
        written.set(position);
    }
}
