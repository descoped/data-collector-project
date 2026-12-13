package io.descoped.dc.core.engine;

/**
 * The place of one item in the stream: its position, whether the item stored anything there or was skipped as an
 * earlier run's entry, and whether it is done. A record dc writes to the page topic has a place in the same order
 * ({@link RecordSlot}).
 */
public sealed class Slot permits RecordSlot {

    /**
     * What a slot's owner is told when the writer has released slots of it.
     */
    public interface Owner {
        /**
         * The writer released slots of this owner.
         *
         * @param count how many
         */
        void released(int count);
    }

    private final String position;
    private final Owner owner;
    private volatile boolean stored;
    private volatile boolean skipped;
    private volatile boolean done;

    Slot(String position, Owner owner) {
        this.position = position;
        this.owner = owner;
    }

    public String position() {
        return position;
    }

    Owner owner() {
        return owner;
    }

    // the item stored something at its position
    void stored() {
        stored = true;
    }

    boolean isStored() {
        return stored;
    }

    // the item did not run: an earlier run wrote its entry, which is released without being written again
    public void skipped() {
        skipped = true;
    }

    boolean isSkipped() {
        return skipped;
    }

    boolean isDone() {
        return done;
    }

    void done() {
        done = true;
    }
}
