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
 * still buffered is the worker's to discard.
 * Each release that holds a stored position is told, in the order of the stream, with its first and last stored
 * position.
 * <p>
 * A record dc writes to the page topic, a feed's page mark with its page or a crawl's commit record, has a place in
 * the same order ({@link RecordSlot}): it is written after every slot before it, and holds back every slot after it
 * until it is done. A feed puts the record of a page in the stream when it asks for the page after it before the page
 * is complete ({@link #record()}), and a crawl the record of a batch when it cuts the batch after it: so no entry of a
 * page is published before the mark of the page before it, the stream is never more than one page past the last page
 * mark, and the resume of a stopped run finds the topic's last position in the first page it reads
 * ({@link CommittedPositions}). The record is written when it is known ({@link #write}), and the slots after it are
 * released once its writer has told what follows from it ({@link #done}); a record known when nothing waits for it is
 * written at once ({@link #record(String, String, byte[], FetchInfo)}). Only the page boundary waits: the entries of
 * a page are published as they are done, and the pages after it are still read ahead.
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
     * Makes the slots of a page's items, after every slot made before them.
     *
     * @param positions the items' positions, in the page's order
     * @param owner     told when slots of the page are released, or {@code null}
     * @return the slots, in the same order
     */
    List<Slot> expect(List<String> positions, Slot.Owner owner) {
        List<Slot> made = new ArrayList<>(positions.size());
        synchronized (lock) {
            for (String position : positions) {
                Slot slot = new Slot(position, owner);
                slots.add(slot);
                made.add(slot);
            }
        }
        return made;
    }

    /**
     * Makes the place of a record not known yet, after every slot made before it: it holds back the slots made after
     * it until it is done.
     *
     * @return the record's slot
     */
    RecordSlot record() {
        RecordSlot slot = new RecordSlot();
        synchronized (lock) {
            slots.add(slot);
        }
        return slot;
    }

    /**
     * Writes a record known now, after every slot made before it, when nothing is to wait for it: its slot is made
     * done, and it is written once every slot before it is.
     *
     * @param position the record's position in the page topic
     * @param key      its content key
     * @param content  the record
     * @param info     the request of a page, or {@code null} for a record of no request
     * @throws IllegalStateException if a publish was refused before
     * @throws TerminationException  when the run was stopped: nothing is written after a stop
     * @throws RuntimeException      the store's failure when it refuses the write
     */
    void record(String position, String key, byte[] content, FetchInfo info) {
        RecordSlot slot = record();
        slot.record(position, key, content, info);
        done(slot);
    }

    /**
     * Writes the record of a slot whose slots before it are all done, with them: the slot still holds back the slots
     * after it until it is done ({@link #done}), and is then passed over.
     *
     * @param slot     the record's slot
     * @param position the record's position in the page topic
     * @param key      its content key
     * @param content  the record
     * @param info     the request of a page, or {@code null} for a record of no request
     * @throws IllegalStateException if a publish was refused before, or a slot before the record is not done
     * @throws TerminationException  when the run was stopped: nothing is written after a stop
     * @throws RuntimeException      the store's failure when it refuses the write
     */
    void write(RecordSlot slot, String position, String key, byte[] content, FetchInfo info) {
        Map<Slot.Owner, Integer> released;
        synchronized (lock) {
            control.check();
            if (failure != null) {
                throw new IllegalStateException("Nothing more is released: an earlier release failed", failure);
            }
            int before = 0;
            for (Slot waiting : slots) {
                if (waiting == slot) {
                    break;
                }
                if (!waiting.isDone()) {
                    throw new IllegalStateException("A record is written only once every slot before it is done");
                }
                before++;
            }
            if (before == slots.size()) {
                throw new IllegalStateException("A record is written only in its place in the stream");
            }
            slot.record(position, key, content, info);
            List<Slot> head = new ArrayList<>();
            for (int i = 0; i < before; i++) {
                head.add(slots.pollFirst());
            }
            // the record's slot stays at the head: it holds back the slots after it until it is done
            head.add(slot);
            released = release(head);
        }
        released.forEach(Slot.Owner::released);
    }

    /**
     * Marks an item or a record done, and writes every done slot at the head of the stream.
     *
     * @param slot the item's or the record's slot
     * @throws IllegalStateException if a publish was refused before
     * @throws TerminationException  when the run was stopped: nothing is written after a stop
     * @throws RuntimeException      the store's failure when it refuses this publish
     */
    void done(Slot slot) {
        Map<Slot.Owner, Integer> released;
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
            released = release(head);
        }
        released.forEach(Slot.Owner::released);
    }

    // writes the slots taken from the head of the stream, and counts those of each owner; a failure stops every later
    // release
    private Map<Slot.Owner, Integer> release(List<Slot> head) {
        try {
            write(head);
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        }
        Map<Slot.Owner, Integer> released = new IdentityHashMap<>();
        for (Slot written : head) {
            if (written.owner() != null) {
                released.merge(written.owner(), 1, Integer::sum);
            }
        }
        return released;
    }

    // the slots in order: a committed one is discarded, one that stored nothing is passed over, and the others are
    // published, those between two records in one publish; a record is written in its place, once
    private void write(List<Slot> head) {
        List<Slot> entries = new ArrayList<>();
        for (Slot slot : head) {
            if (slot instanceof RecordSlot record) {
                publish(entries);
                entries.clear();
                if (record.isStored() && !record.isWritten()) {
                    contentStore.addPaginationDocument(topic, record.position(), record.key(), record.content(),
                            record.info());
                    record.written();
                }
            } else {
                entries.add(slot);
            }
        }
        publish(entries);
    }

    private void publish(List<Slot> entries) {
        if (entries.isEmpty()) {
            return;
        }
        List<String> stored = new ArrayList<>();
        contentStore.lock(topic);
        try {
            List<String> discarded = new ArrayList<>();
            List<String> published = new ArrayList<>();
            for (Slot slot : entries) {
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
}
