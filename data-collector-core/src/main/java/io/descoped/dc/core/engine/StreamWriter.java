package io.descoped.dc.core.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.StoredMessage;
import io.descoped.dc.api.fetch.FetchInfo;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The one writer of a run's stream: nothing else of the engine calls a method of the content store that writes.
 * <p>
 * Each item has a {@link Slot}, made in the order its page gives the items, and pages in the order they come. What an
 * item stores is buffered in the store at its position at once, and the item is done when its steps are. A slot is
 * released when it and every slot before it are done, so the stream is in the source's order whatever order the
 * items finish in; the slots released together are published in one publish. A position an earlier run committed
 * ({@link TopicState}) is discarded instead of published, and a slot that stored nothing is no message and
 * holds nothing back. Once a release fails, nothing more is released and every later item that is done fails; what is
 * still buffered is the worker's to discard.
 * Each release that holds a stored position is told, in the order of the stream, with its first and last stored
 * position.
 * <p>
 * A record dc writes to the page topic, a feed's page or a crawl's commit, has a place in the same order
 * ({@link RecordSlot}): it is written after every slot before it, and holds back every slot after it until it is
 * done. A feed puts the record of a page in the stream when it asks for the page after it before the page is complete
 * ({@link #reserveRecord()}), and a crawl the record of a batch when it cuts the batch after it: so no entry of a page is
 * published before the record of the page before it, the stream is never more than one page past the last record,
 * and the resume of a stopped run finds the topic's last position in the first page it reads ({@link TopicState}).
 * The record is written when it is known ({@link #write}), or, when a slot before it is not done yet (an entry of
 * the list that called the feed), once that slot is, and the slots after it are released once its writer has
 * told what follows from it ({@link #done}); a record known when nothing waits for it is written at once
 * ({@link #writeRecord(PageRecord)}). Only the page boundary waits: the entries of a page are published as they are done,
 * and the pages after it are still read ahead. The page topic numbers each record and gives it the state, under the
 * writer's lock, with the count of messages published before it ({@link PageTopic}).
 */
public final class StreamWriter {

    private final ContentStore contentStore;
    private final String topic;
    private final TopicState committed;
    private final PageTopic pages;
    private final EngineEvents events;
    private final RunControl control;
    private final Object lock = new Object();
    private final ArrayDeque<Slot> slots = new ArrayDeque<>();
    private Throwable failure;
    // the messages the run has published to the topic: where each record is in the stream
    private long published;

    public StreamWriter(ContentStore contentStore, String topic, TopicState committed, EngineEvents events,
                        RunControl control) {
        this.contentStore = contentStore;
        this.topic = topic;
        this.committed = committed;
        this.pages = new PageTopic(contentStore, topic, committed);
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
    public List<Slot> expect(List<String> positions, Slot.Owner owner) {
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
    public RecordSlot reserveRecord() {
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
     * @param pageRecord the record
     * @return the record's slot, which tells when it is written
     * @throws IllegalStateException if a publish was refused before
     * @throws TerminationException  when the run was stopped: nothing is written after a stop
     * @throws RuntimeException      the store's failure when it refuses the write
     */
    public RecordSlot writeRecord(PageRecord pageRecord) {
        RecordSlot slot = reserveRecord();
        slot.fill(pageRecord);
        done(slot);
        return slot;
    }

    /**
     * Does what must see the stream hold still: no slot is released and no record written while it runs. A walk reads
     * its page topic back so, as no record is written meanwhile.
     *
     * @param what what to do
     * @param <T>  what it gives
     * @return what it gave
     * @throws InterruptedException when the thread is interrupted while it reads
     */
    public <T> T held(Held<T> what) throws InterruptedException {
        synchronized (lock) {
            control.check();
            return what.get();
        }
    }

    /**
     * What runs while the stream holds still ({@link #held}).
     *
     * @param <T> what it gives
     */
    @FunctionalInterface
    public interface Held<T> {
        /**
         * Does it.
         *
         * @return what it gives
         * @throws InterruptedException when the thread is interrupted while it reads
         */
        T get() throws InterruptedException;
    }

    /**
     * The id of the page topic's last record as the store holds it now. Called while the stream holds still
     * ({@link #held}), so no record is being written.
     *
     * @return the id, or {@code null} when the page topic has none
     * @throws InterruptedException when the thread is interrupted while it reads
     */
    public UUID lastRecordId() throws InterruptedException {
        UUID[] id = new UUID[1];
        contentStore.last(topic + PageTopic.SUFFIX, message -> id[0] = message.id());
        return id[0];
    }

    /**
     * Reads the records of the page topic between two of them, by their ids: those after the record {@code from} (all
     * from the first when it is {@code null}) to the record {@code to}. Nothing is written. Called while the stream
     * holds still ({@link #held}), or before anything is written.
     *
     * @param from the id of the record before the first one read, or {@code null}
     * @param to   the id of the last record read
     * @param each given each record
     * @throws InterruptedException  when the thread is interrupted while it waits for a record
     * @throws IllegalStateException when the page topic cannot be read to the record
     */
    public void readPages(UUID from, UUID to, Consumer<StoredMessage> each) throws InterruptedException {
        contentStore.read(topic + PageTopic.SUFFIX, from, to, each);
    }

    /**
     * Gives a slot its record, and writes it with the slots before it when they are all done: the slot still holds
     * back the slots after it until it is done ({@link #done}), and is then passed over. A slot before it that is not
     * done, such as an entry of the list that called the feed, which may still run when a page of the feed is
     * complete, holds the record back: it is written in its place once that slot and the record's are done, before any
     * slot after it.
     *
     * @param slot       the record's slot
     * @param pageRecord the record
     * @throws IllegalStateException if a publish was refused before, or the slot is not in the stream
     * @throws TerminationException  when the run was stopped: nothing is written after a stop
     * @throws RuntimeException      the store's failure when it refuses the write
     */
    public void write(RecordSlot slot, PageRecord pageRecord) {
        Map<Slot.Owner, Integer> released;
        synchronized (lock) {
            control.check();
            if (failure != null) {
                throw new IllegalStateException("Nothing more is released: an earlier release failed", failure);
            }
            int before = 0;
            boolean waits = false;
            for (Slot waiting : slots) {
                if (waiting == slot) {
                    break;
                }
                waits |= !waiting.isDone();
                before++;
            }
            if (before == slots.size()) {
                throw new IllegalStateException("A record is written only in its place in the stream");
            }
            slot.fill(pageRecord);
            if (waits) {
                return;
            }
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
    public void done(Slot slot) {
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

    // the slots in order: a committed one is discarded, a skipped one released without a write, one that stored
    // nothing is passed over, and the others are published, those between two records in one publish; a record is
    // written in its place, once
    private void write(List<Slot> head) {
        List<Slot> entries = new ArrayList<>();
        for (Slot slot : head) {
            if (slot instanceof RecordSlot recordSlot) {
                publish(entries);
                entries.clear();
                if (recordSlot.isStored() && !recordSlot.isWritten()) {
                    recordSlot.written(pages.write(recordSlot.pageRecord(), published));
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
        List<String> released = new ArrayList<>();
        contentStore.lock(topic);
        try {
            List<String> discarded = new ArrayList<>();
            List<String> toPublish = new ArrayList<>();
            for (Slot slot : entries) {
                if (slot.isStored()) {
                    released.add(slot.position());
                    (committed.take(slot.position()) ? discarded : toPublish).add(slot.position());
                } else if (slot.isSkipped()) {
                    released.add(slot.position());
                }
            }
            if (!discarded.isEmpty()) {
                contentStore.discard(topic, discarded.toArray(new String[0]));
            }
            if (!toPublish.isEmpty()) {
                contentStore.publish(topic, toPublish.toArray(new String[0]));
                published += toPublish.size();
            }
        } finally {
            contentStore.unlock(topic);
        }
        if (!released.isEmpty()) {
            events.positionsReleased(topic, released.getFirst(), released.getLast());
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
    public void entry(Slot slot, String key, byte[] content, FetchInfo info, Map<String, Object> state) {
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
    public void document(Slot slot, String key, byte[] content, FetchInfo info) {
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
    public void storeRecord(Slot slot, String key, byte[] content) {
        contentStore.bufferDocument(topic, slot.position(), key, content, null);
        slot.stored();
    }

    /**
     * Reads the topic's page topic from its first record to the record at a position, as the store keeps it: a
     * resumed crawl replays its commit records so. Nothing is written.
     *
     * @param position the position of the last record read
     * @param each     given each record's position and what gives its content under a key
     * @throws InterruptedException  when the thread is interrupted while it waits for a record
     * @throws IllegalStateException when the page topic cannot be read to the position
     */
    public void readPages(String position,
                          BiConsumer<String, Function<String, byte[]>> each) throws InterruptedException {
        contentStore.read(topic + PageTopic.SUFFIX, position, each);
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
    public void read(String other, String position, BiConsumer<String, Function<String, byte[]>> each)
            throws InterruptedException {
        contentStore.read(other, position, each);
    }

    /**
     * The position of the last message of a topic.
     *
     * @param other the topic
     * @return the position, or {@code null} when it has none
     */
    public String lastPosition(String other) {
        return contentStore.lastPosition(other);
    }
}
