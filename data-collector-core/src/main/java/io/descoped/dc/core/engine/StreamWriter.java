package io.descoped.dc.core.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.fetch.FetchInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * The one writer of a run's stream: nothing else of the engine calls a method of the content store that writes.
 * <p>
 * Each item has a {@link Slot}, made in the order its page gives the items, and pages in the order they come. What an
 * item stores is buffered in the store at its position at once, and the item is done when its steps are. A slot is
 * released when it and every slot before it are done, so the stream is in the source's order whatever order the
 * items finish in; the slots released together are published in one publish. A position an earlier run committed
 * ({@link CommittedPositions}) is discarded instead of published, and a slot that stored nothing is no message and
 * holds nothing back. Once a release fails, nothing more is released and every later item that is done fails; what is
 * still buffered is the worker's to discard. A page document goes to the page topic at once, when its feed keeps it.
 * Each release that holds a stored position is told, in the order of the stream, with its first and last stored
 * position.
 * <p>
 * The entries of a page that a feed read ahead come after a gate ({@link #gate()}), a slot that stores nothing and is
 * done when the feed opens it ({@link #open(Slot)}): once the page before is complete, and its mark is kept when the
 * feed keeps it. So no entry of a page is published before the mark of the page before it, the stream is never more
 * than one page past the last page mark, and the resume of a stopped run finds the topic's last position in the first
 * page it reads ({@link CommittedPositions}). Only the page boundary waits: the entries of a page are published as
 * they are done, and the pages after it are still read ahead.
 */
final class StreamWriter {

    private final ContentStore contentStore;
    private final String topic;
    private final CommittedPositions committed;
    private final EngineEvents events;
    private final RunControl control;
    private final Object lock = new Object();
    private final ArrayDeque<Slot> slots = new ArrayDeque<>();
    private Throwable failure;

    StreamWriter(ContentStore contentStore, String topic, CommittedPositions committed, EngineEvents events,
                 RunControl control) {
        this.contentStore = contentStore;
        this.topic = topic;
        this.committed = committed;
        this.events = events;
        this.control = control;
    }

    /**
     * Makes the slots of a page's items, after those of the pages before it.
     *
     * @param positions the items' positions, in the page's order
     * @param owner     told when slots of the page are released, or {@code null}
     * @param gate      the gate that holds them back, put before them, or {@code null}
     * @return the slots, in the same order
     */
    List<Slot> expect(List<String> positions, Slot.Owner owner, Slot gate) {
        List<Slot> made = new ArrayList<>(positions.size());
        synchronized (lock) {
            if (gate != null) {
                slots.add(gate);
            }
            for (String position : positions) {
                Slot slot = new Slot(position, owner);
                slots.add(slot);
                made.add(slot);
            }
        }
        return made;
    }

    /**
     * A gate: a slot that stores nothing and holds back the slots after it until it is opened.
     *
     * @return the gate
     */
    static Slot gate() {
        return new Slot(null, null);
    }

    /**
     * Opens a gate, and writes every done slot at the head of the stream; a gate opened before the slots it holds
     * back are made holds nothing back.
     *
     * @param gate the gate
     * @throws IllegalStateException if a publish was refused before
     * @throws TerminationException  when the run was stopped: nothing is written after a stop
     * @throws RuntimeException      the store's failure when it refuses this publish
     */
    void open(Slot gate) {
        done(gate);
    }

    /**
     * Marks an item done, and writes every done slot at the head of the stream.
     *
     * @param slot the item's slot
     * @throws IllegalStateException if a publish was refused before
     * @throws TerminationException  when the run was stopped: nothing is written after a stop
     * @throws RuntimeException      the store's failure when it refuses this publish
     */
    void done(Slot slot) {
        Map<Slot.Owner, Integer> released = new IdentityHashMap<>();
        synchronized (lock) {
            // under the lock: a write that began before the stop ends, and none begins after it
            control.check();
            if (failure != null) {
                throw new IllegalStateException("Nothing more is released: an earlier release failed", failure);
            }
            slot.done();
            List<Slot> head = new ArrayList<>();
            while (!slots.isEmpty() && slots.peekFirst().isDone()) {
                head.add(slots.pollFirst());
            }
            if (head.isEmpty()) {
                return;
            }
            try {
                write(head);
            } catch (RuntimeException | Error e) {
                failure = e;
                throw e;
            }
            for (Slot written : head) {
                if (written.owner() != null) {
                    released.merge(written.owner(), 1, Integer::sum);
                }
            }
        }
        released.forEach(Slot.Owner::released);
    }

    // the slots in order: a committed one is discarded, one that stored nothing is passed over, and the others are
    // published, all in one publish
    private void write(List<Slot> head) {
        List<String> stored = new ArrayList<>();
        contentStore.lock(topic);
        try {
            List<String> discarded = new ArrayList<>();
            List<String> published = new ArrayList<>();
            for (Slot slot : head) {
                if (slot.isStored()) {
                    stored.add(slot.position());
                    (committed.take(slot.position()) ? discarded : published).add(slot.position());
                }
            }
            if (!discarded.isEmpty()) {
                contentStore.discard(topic, discarded.toArray(new String[0]));
            }
            if (!published.isEmpty()) {
                contentStore.publish(topic, published.toArray(new String[0]));
            }
        } finally {
            contentStore.unlock(topic);
        }
        if (!stored.isEmpty()) {
            events.positionsReleased(topic, stored.getFirst(), stored.getLast());
        }
    }

    /**
     * Buffers what an item stores at its position: the item itself, with its state, as the record's entry.
     *
     * @param slot    the item's slot
     * @param key     the content key
     * @param content the item
     * @param info    the request of the response the item is from
     * @param state   the item's state
     */
    void entry(Slot slot, String key, byte[] content, FetchInfo info, Map<String, Object> state) {
        contentStore.bufferPaginationEntryDocument(topic, slot.position(), key, content, info, state);
        slot.stored();
    }

    /**
     * Buffers what an item stores at its position: a document fetched under it.
     *
     * @param slot    the item's slot
     * @param key     the content key
     * @param content the document
     * @param info    the request that fetched it
     */
    void document(Slot slot, String key, byte[] content, FetchInfo info) {
        contentStore.bufferDocument(topic, slot.position(), key, content, info);
        slot.stored();
    }

    /**
     * Buffers a record dc writes itself at an item's position, of no request: a crawl's record of an entry.
     *
     * @param slot    the item's slot
     * @param key     the content key
     * @param content the record
     */
    void storeRecord(Slot slot, String key, byte[] content) {
        contentStore.bufferDocument(topic, slot.position(), key, content, null);
        slot.stored();
    }

    /**
     * Writes a record dc writes itself to the topic's page topic, of no request: a crawl's commit record.
     *
     * @param position the record's position, a {@code CrawlMark}
     * @param key      the content key
     * @param content  the record
     * @throws TerminationException when the run was stopped
     */
    void pageRecord(String position, String key, byte[] content) {
        control.check();
        contentStore.addPaginationDocument(topic, position, key, content, null);
    }

    /**
     * Reads the topic's page topic from its first record to the record at a position, as the store keeps it: a
     * resumed crawl replays its commit records so. Nothing is written.
     *
     * @param position the position of the last record read
     * @param key      the content key read of each record
     * @param each     given each record's position and its content under the key, or {@code null}
     * @throws InterruptedException  when the thread is interrupted while it waits for a record
     * @throws IllegalStateException when the page topic cannot be read to the position
     */
    void readPages(String position, String key, BiConsumer<String, byte[]> each) throws InterruptedException {
        contentStore.read(topic + "-pages", position, (at, contents) -> each.accept(at, contents.apply(key)));
    }

    /**
     * Reads a topic that is not the run's, from its first message to the message at a position: a recrawl reads the
     * topics of the earlier crawl so. Nothing is written.
     *
     * @param other    the topic
     * @param position the position of the last message read
     * @param each     given each message's position and what gives its content under a key
     * @throws InterruptedException  when the thread is interrupted while it waits for a message
     * @throws IllegalStateException when the topic cannot be read to the position
     */
    void read(String other, String position, BiConsumer<String, Function<String, byte[]>> each)
            throws InterruptedException {
        contentStore.read(other, position, each);
    }

    /**
     * The position of the last message of a topic.
     *
     * @param other the topic
     * @return the position, or {@code null} when it has none
     */
    String lastPosition(String other) {
        return contentStore.lastPosition(other);
    }

    /**
     * The most bytes a position of the content store holds, in UTF-8.
     *
     * @return the limit
     */
    int maxPositionBytes() {
        return contentStore.limits().maxPositionBytes();
    }

    /**
     * Writes a page document to the topic's page topic.
     *
     * @param position the page's position, its {@code PageMark}
     * @param content  the page's body
     * @param info     the page's request
     * @throws TerminationException when the run was stopped
     */
    void page(String position, byte[] content, FetchInfo info) {
        control.check();
        contentStore.addPaginationDocument(topic, position, "page", content, info);
    }
}
