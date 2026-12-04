package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.handler.DocumentParserFeature;
import io.descoped.dc.api.http.BodyHandler;
import io.descoped.dc.api.model.Items;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.StreamItems;
import io.descoped.dc.core.executor.CommittedPositions;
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
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * The {@code items} step of a function: it splits the response into items, gives each its slot in the stream, in
 * order, and starts each item on a thread of its own once it has a place.
 * <p>
 * The items are counted first: a response without items ends the stream, and the function's later steps do not run.
 * The positions an earlier run committed are found in the page now. Then the function's {@code next} values are read,
 * and the items start, each with its key as {@code position} and its own variables, read from the item. The entry
 * limit can end the stream before an item. An item stream ({@code json-items}, {@code xml-items}) is read from its
 * file twice, once to count and once to start the items, so its items are never all in memory; the items it started
 * are waited for at each thousand, and those of a split by a query at each batch, when one is set. Once an item has
 * failed, or the entry limit has ended the stream, no item starts any more and the rest of the response is not read.
 */
final class ItemFanOut {

    private static final Logger LOG = LoggerFactory.getLogger(ItemFanOut.class);
    // an item stream waits for its items at each thousand
    private static final int STREAM_BATCH = 1000;
    // wakes every wait for a batch at once
    private static final int ALL = Integer.MAX_VALUE / 2;

    private final QueryRunner queries;
    private final StreamWriter writer;
    private final CommittedPositions committed;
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
     *                  no wait ({@code data.collector.parallel.queueBuffer.threshold})
     */
    ItemFanOut(QueryRunner queries, StreamWriter writer, CommittedPositions committed, EntryLimit limit, Places places,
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
     * @param page      the page of a paginate, or {@code null}
     * @param nexts     reads the function's {@code next} values, once the items are counted
     * @param itemSteps what each item does
     * @return {@code false} when the response has no items, which ends the stream
     */
    boolean run(Items items, String function, Frame frame, TaskGroup group, Page page, Runnable nexts,
                ItemSteps itemSteps) {
        DocumentParserFeature parser = QueryRunner.parser(items.split());
        boolean streamed = items.split() instanceof StreamItems;
        List<Object> parts = new ArrayList<>();
        List<String> positions = new ArrayList<>();
        each(items.split(), frame, parser, streamed, part -> {
            positions.add(queries.text(items.key(), new Doc(part, null), frame.body(), frame.variables()));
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
        if (page != null) {
            page.expected(positions.size());
        }
        committed.committedInPage(page == null ? null : page.position(), positions);
        List<Slot> slots = writer.expect(positions, page);
        nexts.run();
        limit.itemsStep();
        Starter starter = new Starter(items, function, frame, group, page, parser, slots, itemSteps,
                streamed ? STREAM_BATCH : batch);
        try {
            if (streamed) {
                each(items.split(), frame, parser, true, starter);
            } else {
                parts.forEach(starter);
            }
        } catch (NoMoreItems _) {
            // the limit ended the stream, or an item failed: the rest of the response is not read
        }
        return true;
    }

    // ends the walk over the items once no more of them start, so an item stream is not read to its end for nothing;
    // it never leaves this class
    private static final class NoMoreItems extends RuntimeException {
        private static final long serialVersionUID = 1L;

        NoMoreItems() {
            super(null, null, false, false);
        }
    }

    // the parts of the response, by its split query or from its item stream
    private void each(Query split, Frame frame, DocumentParserFeature parser, boolean streamed, Consumer<Object> part) {
        if (!streamed) {
            queries.list(split, frame.document(), frame.variables()).forEach(part);
            return;
        }
        // an item stream is read from the file its response went to; only a get streams its response
        BodyHandler<Path> file = frame.response().response().<Path>bodyHandler().orElseThrow();
        try (InputStream in = new FileInputStream(file.body().toFile())) {
            parser.tokenDeserializer(in, part);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // starts the items in order, each with its slot, until the limit ends the stream
    private final class Starter implements Consumer<Object> {
        private final Items items;
        private final String function;
        private final Frame frame;
        private final TaskGroup group;
        private final Page page;
        private final DocumentParserFeature parser;
        private final List<Slot> slots;
        private final ItemSteps itemSteps;
        private final int every;
        // the items started that are done, failed or not, since the last wait
        private final Semaphore ended = new Semaphore(0);
        // set by the first item that fails, which alone wakes the waits: two releases of ALL would overflow
        private final AtomicBoolean failed = new AtomicBoolean();
        private int next;
        private int started;

        Starter(Items items, String function, Frame frame, TaskGroup group, Page page, DocumentParserFeature parser,
                List<Slot> slots, ItemSteps itemSteps, int every) {
            this.items = items;
            this.function = function;
            this.frame = frame;
            this.group = group;
            this.page = page;
            this.parser = parser;
            this.slots = slots;
            this.itemSteps = itemSteps;
            this.every = every;
        }

        @Override
        public void accept(Object part) {
            if (failed.get()) {
                throw new NoMoreItems();
            }
            if (limit.isReached()) {
                if (page != null) {
                    page.cut();
                }
                throw new NoMoreItems();
            }
            Slot slot = slots.get(next++);
            Doc item = new Doc(part, parser.serialize(part));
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

        // the items started since the last wait are done, or one has failed
        private void awaitStarted() {
            LOG.warn("Wait for buffered futures to complete at: {}", started);
            try {
                ended.acquire(every);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ExecutionException(e);
            }
        }

        // the item's variables: its key as position, then its own, each read from the item
        private Map<String, Object> variables(Doc item) {
            Map<String, Object> variables = new LinkedHashMap<>(frame.variables());
            variables.put("position", queries.text(items.key(), item, frame.body(), variables));
            items.variables().forEach((name, query) ->
                    variables.put(name, queries.text(query, item, frame.body(), variables)));
            return variables;
        }
    }
}
