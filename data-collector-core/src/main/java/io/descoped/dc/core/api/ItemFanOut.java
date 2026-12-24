package io.descoped.dc.core.api;

import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.api.Items;
import io.descoped.dc.api.model.api.StreamItems;
import io.descoped.dc.core.document.DocumentKind;
import io.descoped.dc.core.document.DocumentParserFeature;
import io.descoped.dc.core.engine.Doc;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.engine.EntryLimit;
import io.descoped.dc.core.engine.Listing;
import io.descoped.dc.core.engine.Page;
import io.descoped.dc.core.engine.Places;
import io.descoped.dc.core.engine.QueryRunner;
import io.descoped.dc.core.engine.Slot;
import io.descoped.dc.core.engine.StreamWriter;
import io.descoped.dc.core.engine.TaskGroup;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.http.BodyHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The {@code items} step of a function: it splits the response into items, gives each its slot in the stream, in
 * order, and starts each item on a thread of its own once it has a place.
 * <p>
 * The items are counted first: a response without items ends the stream, and the function's later steps do not run.
 * The positions an earlier run wrote are found in the page now, by its listing ({@link Listing#skips}). The items of a
 * request function or a journey are a list: its {@code pass} record goes in the stream before its entries, when it
 * starts a pass, and its {@code end} record after them, which is written once every entry of it is. Then the
 * function's {@code next} values are read, and the items start, each with its key as {@code key} and its own
 * variables, read from the item. An item an earlier run wrote does not start: it makes no request, and its slot is
 * released without a write, unless its steps reach a listing of their own, which runs to keep its records. The entry
 * limit can end the stream before an item. An item stream ({@code json-items}, {@code xml-items}) is read from its
 * file twice, once to count and once to start the items, so its items are never all in memory; the items it started
 * are waited for at each thousand, and those of a split by a query at each batch, when one is set. Once an item has
 * failed, or the entry limit has ended the stream, no item starts any more and the rest of the response is not read.
 */
public final class ItemFanOut {

    private static final Logger LOG = LoggerFactory.getLogger(ItemFanOut.class);
    // an item stream waits for its items at each thousand
    private static final int STREAM_BATCH = 1000;
    // wakes every wait for a batch at once
    private static final int ALL = Integer.MAX_VALUE / 2;

    private final QueryRunner queries;
    private final StreamWriter writer;
    private final TopicState committed;
    private final EntryLimit limit;
    private final Places places;
    private final EngineEvents events;
    private final int batch;

    /**
     * The fan-out of a run.
     *
     * @param queries   the queries
     * @param writer    the writer of the stream
     * @param committed what an earlier run committed
     * @param limit     the entry limit
     * @param places    the places of the run
     * @param events    what the engine reports
     * @param batch     how many items of a response split by a query start before they are waited for, or 0 for
     *                  no wait ({@code data.collector.worker.item-batch})
     */
    public ItemFanOut(QueryRunner queries, StreamWriter writer, TopicState committed, EntryLimit limit, Places places,
                      EngineEvents events, int batch) {
        this.queries = queries;
        this.writer = writer;
        this.committed = committed;
        this.limit = limit;
        this.places = places;
        this.events = events;
        this.batch = batch;
    }

    /**
     * What an item does: its steps, in its frame.
     */
    interface ItemSteps {
        /**
         * Runs the steps of an item.
         *
         * @param item the item's frame
         */
        void run(Frame item);
    }

    /**
     * Runs the step.
     *
     * @param items     the step
     * @param function  the id of the function the step is in
     * @param frame     the frame of the function
     * @param group     the group the items start in, owned by the calling thread
     * @param page      the page of a feed, or {@code null}
     * @param listing   the listing of the step: its feed's, or a list's; {@code null} in a dry run
     * @param nested    whether an item's steps reach a listing of their own, so an item skipped as written still runs
     * @param nexts     reads the function's {@code next} values, once the items are counted
     * @param itemSteps what each item does
     * @return {@code false} when the response has no items, which ends the stream
     */
    boolean run(Items items, String function, Frame frame, TaskGroup group, Page page, Listing listing,
                boolean nested, Runnable nexts, ItemSteps itemSteps) {
        DocumentParserFeature parser = items.split() instanceof StreamItems stream ? QueryRunner.stream(stream) : null;
        boolean streamed = parser != null;
        List<Doc> parts = new ArrayList<>();
        List<String> positions = new ArrayList<>();
        each(items.split(), frame, parser, part -> {
            positions.add(queries.text(items.key(), part, frame.responseDocument(), frame.variables()));
            if (!streamed) {
                parts.add(part);
            }
        });
        if (positions.isEmpty()) {
            LOG.warn("Reached end of stream! No more elements");
            if (page != null) {
                page.endOfStream();
            }
            return false;
        }
        Set<String> skipped = listing == null ? Set.of() : listing.skips(positions);
        committed.commit(skipped);
        if (page != null) {
            page.expected(positions, skipped.size());
        }
        // a list's pass is in the stream before its entries, and its end after them
        boolean list = page == null && listing != null;
        if (list && listing.startsPass()) {
            writer.writeRecord(listing.pass(null));
        }
        List<Slot> slots = writer.expect(positions, page);
        if (list) {
            writer.writeRecord(listing.end(positions));
        }
        nexts.run();
        limit.itemsStep();
        Starter starter = new Starter(items, function, frame, group, page, slots, nested ? Set.of() : skipped,
                itemSteps, streamed ? STREAM_BATCH : batch);
        start(starter, items, frame, parser, streamed ? null : parts);
        return true;
    }

    // starts each item, from the parts read already or, with none, from the stream of the response as it is read
    private void start(Starter starter, Items items, Frame frame, DocumentParserFeature parser, List<Doc> parts) {
        try {
            if (parts == null) {
                each(items.split(), frame, parser, starter);
            } else {
                parts.forEach(starter);
            }
        } catch (NoMoreItems _) {
            // the limit ended the stream, or an item failed: the rest of the response is not read
        }
    }

    // ends the walk over the items once no more of them start, so an item stream is not read to its end for nothing;
    // it never leaves this class
    private static final class NoMoreItems extends RuntimeException {
        private static final long serialVersionUID = 1L;

        NoMoreItems() {
            super(null, null, false, false);
        }
    }

    // the items of the response, by its split query, or from its item stream when it has a parser
    private void each(Query split, Frame frame, DocumentParserFeature parser, Consumer<Doc> item) {
        if (parser == null) {
            queries.items(split, frame.document(), frame.variables()).forEach(item);
            return;
        }
        // an item stream is read from the file its response went to; only a get streams its response
        BodyHandler<Path> file = frame.response().response().<Path>bodyHandler().orElseThrow();
        requireReadable(frame.response().info().contentType(), file.body());
        try (InputStream in = new FileInputStream(file.body().toFile())) {
            parser.tokenDeserializer(in, part -> item.accept(Doc.item(part, parser::serialize)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // an item stream does not read a binary document either. A gzip file was decompressed as it was downloaded, so
    // what the answer calls gzip is known by what the file holds now
    private static void requireReadable(String contentType, Path file) {
        byte[] first;
        try (InputStream in = new FileInputStream(file.toFile())) {
            first = in.readNBytes(DocumentKind.SNIFFED_BYTES);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        DocumentKind kind = DocumentKind.of(contentType, first);
        if (kind == DocumentKind.GZIP) {
            kind = DocumentKind.of(null, first);
        }
        if (kind.isBinary() && first.length > 0) {
            throw QueryRunner.binary(kind);
        }
    }

    // starts the items in order, each with its slot, until the limit ends the stream
    private final class Starter implements Consumer<Doc> {
        private final Items items;
        private final String function;
        private final Frame frame;
        private final TaskGroup group;
        private final Page page;
        private final List<Slot> slots;
        // the items skipped as written that do not run
        private final Set<String> skipped;
        private final ItemSteps itemSteps;
        private final int every;
        // the items started that are done, failed or not, since the last wait
        private final Semaphore ended = new Semaphore(0);
        // set by the first item that fails, which alone wakes the waits: two releases of ALL would overflow
        private final AtomicBoolean failed = new AtomicBoolean();
        private int next;
        private int started;

        Starter(Items items, String function, Frame frame, TaskGroup group, Page page,
                List<Slot> slots, Set<String> skipped, ItemSteps itemSteps, int every) {
            this.items = items;
            this.function = function;
            this.frame = frame;
            this.group = group;
            this.page = page;
            this.slots = slots;
            this.skipped = skipped;
            this.itemSteps = itemSteps;
            this.every = every;
        }

        @Override
        public void accept(Doc item) {
            if (failed.get()) {
                throw new NoMoreItems();
            }
            Slot slot = slots.get(next);
            // an entry an earlier run wrote makes no request: it is no entry of the limit, which counts what this run
            // writes (a run under the limit of the run before it goes on past what that one wrote), and it is
            // released in its place without being written again; the position is taken here, once, as the entry's
            // store would take it
            if (skipped.contains(slot.position()) && committed.take(slot.position())) {
                next++;
                slot.skipped();
                group.fork(() -> release(slot));
                return;
            }
            if (limit.isReached()) {
                if (page != null) {
                    page.cut();
                }
                throw new NoMoreItems();
            }
            next++;
            // the item is written before it starts, as its store will store it
            item.bytes();
            Map<String, Object> variables = variables(item);
            places.take();
            // an item that failed gave its place back after it said so: a place taken then starts nothing
            if (failed.get()) {
                places.give();
                throw new NoMoreItems();
            }
            limit.itemStarted();
            // a fork into a group that an item's failure has just cancelled starts nothing, and the place taken for
            // it is not given back: the run is failing then, and its places end with it
            group.fork(() -> runItem(frame.item(variables, item, slot), slot));
            events.itemStarted(items.kind(), function);
            if (every > 0 && ++started % every == 0) {
                awaitStarted();
            }
        }

        // an item's steps, under its place; a failure stops the starts before the place is given back
        private void runItem(Frame itemFrame, Slot slot) {
            try {
                itemSteps.run(itemFrame);
                writer.done(slot);
            } catch (RuntimeException | Error e) {
                if (failed.compareAndSet(false, true)) {
                    ended.release(ALL);
                }
                throw e;
            } finally {
                places.give();
                ended.release();
            }
        }

        // a skipped item's slot released in its place; a release that fails stops the starts, as an item's failure
        // does. It took no place and is not waited for
        private void release(Slot slot) {
            try {
                writer.done(slot);
            } catch (RuntimeException | Error e) {
                if (failed.compareAndSet(false, true)) {
                    ended.release(ALL);
                }
                throw e;
            }
        }

        // the items started since the last wait are done, or one has failed
        private void awaitStarted() {
            LOG.warn("Waiting for buffered futures to complete at: {}", started);
            try {
                ended.acquire(every);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RunFailedException(e);
            }
        }

        // the item's variables: its key as key, then its own, each read from the item
        private Map<String, Object> variables(Doc item) {
            Map<String, Object> variables = new LinkedHashMap<>(frame.variables());
            variables.put("key", queries.text(items.key(), item, frame.responseDocument(), variables));
            items.variables().forEach((name, query) ->
                    variables.put(name, queries.value(query, item, frame.responseDocument(), variables)));
            return variables;
        }
    }
}
