package io.descoped.dc.core.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.HttpRequestInfo;
import io.descoped.dc.core.executor.CommittedPositions;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The one writer of a run's stream: nothing else of the engine calls a method of the content store that writes.
 * <p>
 * Each item has a {@link Slot}, made in the order its page gives the items, and pages in the order they come. An
 * item stores into its slot, and is done when its steps are. A slot is written when it and every slot before it are
 * done, so the stream is in the source's order whatever order the items finish in; slots that are written together go
 * out in one publish. A slot is written once: a position an earlier run committed ({@link CommittedPositions}) is not
 * written again, and a slot that holds nothing is no message. Once a publish is refused, nothing more is written and
 * every later item that is done fails. A page document goes to the page topic at once, when its paginate says so.
 */
final class StreamWriter {

    private final ContentStore contentStore;
    private final String topic;
    private final CommittedPositions committed;
    private final Object lock = new Object();
    private final ArrayDeque<Slot> slots = new ArrayDeque<>();
    private Throwable failure;

    StreamWriter(ContentStore contentStore, String topic, CommittedPositions committed) {
        this.contentStore = contentStore;
        this.topic = topic;
        this.committed = committed;
    }

    /**
     * Makes the slots of a page's items, after those of the pages before it.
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
     * Marks an item done, and writes every done slot at the head of the stream.
     *
     * @param slot the item's slot
     * @throws IllegalStateException if a publish was refused before
     * @throws RuntimeException      the store's failure when it refuses this publish
     */
    void done(Slot slot) {
        Map<Slot.Owner, Integer> released = new IdentityHashMap<>();
        synchronized (lock) {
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

    // the slots in order: a committed one or an empty one is no message; the others are buffered and published, one
    // publish for all of them, but a position that is in it already starts a publish of its own
    private void write(List<Slot> head) {
        contentStore.lock(topic);
        try {
            List<String> batch = new ArrayList<>();
            Set<String> inBatch = new HashSet<>();
            for (Slot slot : head) {
                if (committed.take(slot.position()) || slot.parts().isEmpty()) {
                    continue;
                }
                if (!inBatch.add(slot.position())) {
                    publish(batch);
                    inBatch.clear();
                    inBatch.add(slot.position());
                }
                buffer(slot);
                batch.add(slot.position());
            }
            publish(batch);
        } finally {
            contentStore.unlock(topic);
        }
    }

    private void buffer(Slot slot) {
        for (Slot.Part part : slot.parts()) {
            if (part.isEntry()) {
                contentStore.bufferPaginationEntryDocument(topic, slot.position(), part.key(), part.content(),
                        part.info(), part.state());
            } else {
                contentStore.bufferDocument(topic, slot.position(), part.key(), part.content(), part.info());
            }
        }
    }

    private void publish(List<String> batch) {
        if (!batch.isEmpty()) {
            contentStore.publish(topic, batch.toArray(new String[0]));
            batch.clear();
        }
    }

    /**
     * Writes a page document to the topic's page topic.
     *
     * @param position the page's position
     * @param content  the page's body
     * @param info     the page's request
     */
    void page(String position, byte[] content, HttpRequestInfo info) {
        contentStore.addPaginationDocument(topic, position, "page", content, info);
    }
}
