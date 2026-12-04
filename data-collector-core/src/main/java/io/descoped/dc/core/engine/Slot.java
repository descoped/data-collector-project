package io.descoped.dc.core.engine;

import io.descoped.dc.api.content.HttpRequestInfo;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The place of one item in the stream: its position, and what the item stores, in the order it stores it, until the
 * writer of the stream writes it. Only the item's own thread stores into it; the writer reads it once the item is
 * done.
 */
final class Slot {

    /**
     * What a slot's owner is told when the writer has released slots of it.
     */
    interface Owner {
        /**
         * The writer released slots of this owner.
         *
         * @param count how many
         */
        void released(int count);
    }

    /**
     * One stored content.
     *
     * @param key     the content key
     * @param content the bytes
     * @param info    the request that fetched it
     * @param state   the state of an item stored as it is, or {@code null} for a fetched document
     */
    record Part(String key, byte[] content, HttpRequestInfo info, Map<String, Object> state) {

        /**
         * Whether the part is the item itself, which the manifest names an entry; else it is a fetched document.
         *
         * @return whether it is the item
         */
        boolean isEntry() {
            return state != null;
        }
    }

    private final String position;
    private final Owner owner;
    private final List<Part> parts = new ArrayList<>();
    private volatile boolean done;

    Slot(String position, Owner owner) {
        this.position = position;
        this.owner = owner;
    }

    String position() {
        return position;
    }

    Owner owner() {
        return owner;
    }

    void add(Part part) {
        parts.add(part);
    }

    List<Part> parts() {
        return parts;
    }

    boolean isDone() {
        return done;
    }

    void done() {
        done = true;
    }
}
