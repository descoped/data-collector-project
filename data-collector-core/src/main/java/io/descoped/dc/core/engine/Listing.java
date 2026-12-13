package io.descoped.dc.core.engine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.value.ValueText;
import io.descoped.dc.core.value.Values;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A listing as a run reaches it: an {@code items} step, of a feed (many pages) or of a request function or a journey
 * (one page, a list). Its positions are the keys of its items. A listing runs once a run on its call path (an items
 * step under items is refused), so its key is the hash of its kind and its call path from the start function
 * (the path of its frame, {@code Frame.path()} in {@code api}); the values its function reads (the hash of its
 * parameters, as {@link #values} gives it) are a field of its records.
 * <p>
 * A pass of a listing is one traversal of it from its start to its end, possibly over several runs. It writes a
 * {@code pass} record before its first entry and an {@code end} record after its last; a feed writes a {@code page}
 * record after each page it keeps ({@link RecordPosition}). How a listing starts is decided by the summary of its key
 * in the state the run starts with ({@link TopicState#summary}):
 * <table>
 * <caption>How a listing starts</caption>
 * <tr><th>Its summary</th><th>The same values</th><th>Other values</th></tr>
 * <tr><td>none</td><td colspan="2">a new pass from the start, which skips nothing</td></tr>
 * <tr><td>in a pass: its last record is its {@code pass}, or a {@code page} with a next page</td><td>it resumes: a
 * feed at the next page, or at the page its pass started at; a list lists again. Its first page, the open page, skips
 * each position the topic holds after the key's last record, each once, read back from the topic; they are every
 * position written since, those of other listings too, which the open page may give</td><td>a new pass that replaces
 * the one not ended: every page skips the positions written to the topic since that pass started, or the first pass
 * it replaced in turn, each once, read back from the topic; they are every position written in that window, those of
 * other listings too, which a page of this one may give</td></tr>
 * <tr><td>ended with carried values: its {@code end} holds what its feed's {@code carry} lines read</td><td>a new
 * pass from the carried values, which skips nothing: its first page is a carried paging value, or the feed's start
 * with each carried parameter in its place, but one the task gives</td><td>a new pass from the start, which skips
 * nothing: carried values belong to their values</td></tr>
 * <tr><td>ended: its {@code end}, or a {@code page} without a next page</td><td>a new pass: a feed reads its last page
 * again and skips the positions that page released, or starts at the page after it when the feed ended at a page
 * without items; a list lists again and skips the positions its end released, wherever the source puts them now
 * </td><td>a new pass from the start, which skips nothing</td></tr>
 * </table>
 * A page record and a list's end keep the hashes of every position they released in the state only
 * ({@link TopicState#summary}), never in their own fields, so a mark holds them once; past {@value #MOST_RELEASED}
 * positions they keep none, and a page or list read again then skips its entries up to its last one, in its order.
 * A pass keeps its carried values in every record but its {@code end}, so a pass that goes on in a later run sees them
 * again.
 * A new pass after one that ended keeps in its {@code pass} record what that pass ended at, so a run that stops before
 * the new pass's first page is kept reads that page again the same way. A position a source gives again in a later,
 * new pass is written again: that is the rule, as a key with a version makes it the normal case.
 * <p>
 * A listing that a feed's page calls outside its items step runs once for each page, on one call path: its pages share
 * one key, and a later run skips by the records of the last of them (an odd behaviour of the engine).
 */
public final class Listing {

    /**
     * The kind of a feed's listing.
     */
    public static final String FEED = "feed";

    /**
     * The kind of a list: the items of a request function or a journey.
     */
    public static final String LIST = "list";

    // the most positions a page or a list's end lists as released; past it, one read again skips up to its last entry
    static final int MOST_RELEASED = 10_000;

    private static final String KIND = "kind";
    private static final String AT = "at";
    private static final String FUNCTION = "function";
    private static final String VALUES = "values";
    private static final String FROM = "from";
    private static final String START = "start";
    private static final String REREAD = "reread";
    private static final String PAGE = "page";
    private static final String NEXT = "next";
    private static final String LAST = "last";
    static final String RELEASED = "released";
    private static final String CARRY = "carry";
    private static final String CARRIED = "carried";
    // the time a pass that carries it started, kept in every record of the pass but its end
    private static final String STARTED = "started";
    // where the pass before an overlapping pass started in the page topic, kept in every record of the pass but its end
    private static final String OVERLAP = "overlap";
    // the status a restarted pass was refused with
    private static final String STATUS = "status";
    // the fields of a feed's last page, which a summary keeps from one record of its pass to the next
    private static final List<String> PAGE_FIELDS = List.of(PAGE, NEXT, LAST, RELEASED);

    /**
     * How a pass of a listing starts.
     */
    public enum From {
        /**
         * A new pass from the start.
         */
        START,
        /**
         * A new pass after a pass that ended.
         */
        END,
        /**
         * A new pass from the values the pass before carried.
         */
        CARRIED,
        /**
         * A new pass that replaces a pass an earlier run did not end, with other values.
         */
        REPLACES,
        /**
         * The pass an earlier run did not end, with the same values, goes on.
         */
        RESUMES,
        /**
         * A new pass that replaces a pass whose first request the source refused with a restart status.
         */
        RESTART;

        String text() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final String kind;
    private final String key;
    private final String function;
    private final String values;
    private final ObjectNode summary;
    private final From from;
    // the values carried from the pass before that this pass is in, by name
    private final Map<String, Object> carried = new LinkedHashMap<>();
    // the first page skips its entries up to each of these, in its order, and those whose hash is released
    private final List<String> upTo = new ArrayList<>();
    private Set<String> released;
    // the first page of a pass that goes on skips the positions the topic holds after the key's last record, each once
    private final Set<String> openPage = new HashSet<>();
    // whether the first page is the last page of the pass before, read again
    private boolean rereads;
    // every page skips the positions a replaced pass wrote, or the pass before an overlapping pass listed, each once
    private final Set<String> replaced = ConcurrentHashMap.newKeySet();
    // when the pass started, for a feed that carries the time; null for one that does not
    private Instant started;
    // where the pass before an overlapping pass started in the page topic; null for a pass that does not overlap
    private JsonNode overlap;
    // where the pass this one replaces started in the stream, which this one keeps as its own start, so that a pass
    // that replaces it in turn skips what both wrote; null for a pass that replaces none
    private JsonNode since;
    // the paging value the pass started at, kept in every record of the pass but its end for a feed with a restart
    // line, which starts the pass over from it; the status a restarted pass was refused with
    private boolean keepsStart;
    private Object passStart;
    private int status;
    private boolean first = true;
    // the fields of the last page the pass kept, in this run or in one before
    private ObjectNode lastPage;

    private Listing(String kind, String key, String function, String values, ObjectNode summary, From from) {
        this.kind = kind;
        this.key = key;
        this.function = function;
        this.values = values;
        this.summary = summary;
        this.from = from;
    }

    /**
     * The listing of an items step as the run reaches it, and how its pass starts.
     *
     * @param kind     {@link #FEED} or {@link #LIST}
     * @param path     the call path of its function from the start function
     * @param function the id of its function
     * @param values   the hash of the values its function reads ({@link #values})
     * @param state    what the run read when it started
     * @return the listing
     * @throws InterruptedException when the thread is interrupted while a replaced pass is read back
     */
    public static Listing of(String kind, String path, String function, String values, TopicState state)
            throws InterruptedException {
        String key = key(kind, path);
        ObjectNode summary = state.summary(key);
        if (summary == null || !kind.equals(summary.path(KIND).asText())) {
            return new Listing(kind, key, function, values, null, From.START);
        }
        boolean inPass = isOpen(summary);
        if (!values.equals(summary.path(VALUES).asText(null))) {
            if (!inPass) {
                return new Listing(kind, key, function, values, null, From.START);
            }
            Listing replacing = new Listing(kind, key, function, values, null, From.REPLACES);
            replacing.since = summary.get(PageTopic.SINCE);
            replacing.replaced.addAll(state.writtenSince(replacing.since));
            return replacing;
        }
        boolean feed = FEED.equals(kind);
        if (!inPass && summary.get(CARRY) instanceof ObjectNode carry) {
            Listing carrying = new Listing(kind, key, function, values, summary, From.CARRIED);
            carrying.carried.putAll(values(carry));
            return carrying;
        }
        if (!inPass && feed && summary.path(PAGE).isNull()) {
            // the pass before kept no page: nothing to go on from
            return new Listing(kind, key, function, values, null, From.START);
        }
        return going(kind, key, function, values, summary, inPass, state);
    }

    // a listing that goes on from the summary of its key: in its pass, whose open page skips what the topic holds after
    // the key's last record, or after the pass that ended
    private static Listing going(String kind, String key, String function, String values, ObjectNode summary,
                                 boolean inPass, TopicState state) throws InterruptedException {
        boolean feed = FEED.equals(kind);
        Listing listing = new Listing(kind, key, function, values, summary, inPass ? From.RESUMES : From.END);
        if (inPass) {
            listing.goesOnInPass(summary);
            listing.openPage.addAll(state.writtenSince(summary.get(PageTopic.STREAM_AT)));
        }
        listing.rereads = inPass ? summary.path(REREAD).asBoolean() : !feed || summary.path(NEXT).isNull();
        if (listing.rereads) {
            // a summary that lists no released positions leaves them null, which is not the same as none
            listing.released = summary.get(RELEASED) instanceof ArrayNode hashes ? released(hashes) : null;
            if (listing.released == null && summary.path(LAST).isTextual()) {
                listing.upTo.add(summary.get(LAST).asText());
            }
        }
        if (feed && summary.has(PAGE)) {
            listing.lastPage = pageFields(summary);
        }
        return listing;
    }

    // what a listing that goes on in its pass takes from its summary: the values carried from the pass before, when
    // the pass started, and the paging value it started at
    private void goesOnInPass(ObjectNode summary) {
        if (summary.get(CARRIED) instanceof ObjectNode carriedValues) {
            carried.putAll(values(carriedValues));
        }
        if (summary.path(STARTED).isTextual()) {
            started = Instant.parse(summary.get(STARTED).asText());
        }
        if (summary.has(START)) {
            passStart = MarkValues.value(summary.get(START));
        }
        if (summary.get(OVERLAP) instanceof ObjectNode overlapAt) {
            overlap = overlapAt;
        }
    }

    // the values of a mark's object, by name
    private static Map<String, Object> values(ObjectNode object) {
        Map<String, Object> values = new LinkedHashMap<>();
        object.properties().forEach(entry -> values.put(entry.getKey(), MarkValues.value(entry.getValue())));
        return values;
    }

    // the values as a mark's object
    private static ObjectNode json(Map<String, Object> values) {
        ObjectNode object = JsonNodeFactory.instance.objectNode();
        values.forEach((name, value) -> object.set(name, MarkValues.json(value)));
        return object;
    }

    // the hashes a list of them holds
    private static Set<String> released(ArrayNode hashes) {
        Set<String> released = new HashSet<>();
        hashes.forEach(hash -> released.add(hash.asText()));
        return released;
    }

    /**
     * The key of a listing: the hash of its kind and its call path.
     *
     * @param kind the kind
     * @param path the call path of its function
     * @return the key, 16 hex digits
     */
    public static String key(String kind, String path) {
        return MarkValues.key(kind, path);
    }

    /**
     * Whether a summary is of a listing in a pass, whose page after its last record is open: its last record is its
     * {@code pass}, or a {@code page} with a next page.
     *
     * @param summary the summary
     * @return whether it is in a pass
     */
    static boolean isOpen(ObjectNode summary) {
        String at = summary.path(AT).asText();
        return RecordPosition.PASS.equals(at)
                || RecordPosition.PAGE.equals(at) && !summary.path(NEXT).isNull() && summary.has(NEXT);
    }

    /**
     * The hash of the values a function reads, which the records of its listing hold: each parameter it declares, in
     * order, by its name and its value as text ({@code null} for none). A value under a secret name is left out: a
     * parameter whose name is secret ({@link Masking#isSecret}, which holds for every header a login gives), and one
     * that a header of the function whose name is secret reads, so no digest of a secret reaches the stream and a new
     * key or token does not start the pass over. Nothing else counts: the parameters of the specification are not the
     * function's, and a run with other ones resumes the listing as the same, unless its topic reads them. The same
     * function with other parameters (another folder, another job) starts another pass.
     *
     * @param parameters the names of the function's parameters
     * @param headers    the function's headers
     * @param variables  the variables the function starts with, its parameters among them
     * @param masking    what tells a secret name
     * @return the hash ({@link MarkValues#hash})
     */
    public static String values(List<String> parameters, Map<String, List<Value>> headers,
                                Map<String, Object> variables, Masking masking) {
        Set<String> underASecret = new HashSet<>();
        headers.forEach((header, headerValues) -> {
            if (masking.isSecret(header)) {
                headerValues.forEach(value -> underASecret.addAll(Values.names(value)));
            }
        });
        Map<String, String> read = new LinkedHashMap<>();
        for (String name : parameters) {
            if (!masking.isSecret(name) && !underASecret.contains(name)) {
                read.put(name, variables.containsKey(name) ? ValueText.of(variables.get(name)) : null);
            }
        }
        return MarkValues.hash(read);
    }

    public String key() {
        return key;
    }

    public From from() {
        return from;
    }

    /**
     * The values carried from the pass before that the pass is in: those it started from, also when it goes on.
     *
     * @return the values by name; empty for none
     */
    public Map<String, Object> carried() {
        return Collections.unmodifiableMap(carried);
    }

    /**
     * Gives a feed that carries the time its pass started that time: a new pass starts now; a pass that goes on keeps
     * the time it started at, which its records hold.
     *
     * @param now the time now, from the worker's clock
     */
    public void starts(Instant now) {
        if (from != From.RESUMES || started == null) {
            started = now;
        }
    }

    /**
     * When the pass started, for a feed that carries the time.
     *
     * @return the time, or {@code null} for a feed that does not carry it
     */
    public Instant started() {
        return started;
    }

    /**
     * Makes a pass from a carried time with an overlap skip every position the pass before it listed, each once: the
     * positions its {@code page} records released, those it wrote and those it skipped as the pass before it had
     * listed them, read back from the page topic from that pass's {@code pass} record to its end. A pass that goes on
     * in a later run reads them back the same way, from where its records keep that the pass before started.
     *
     * @param state what the run read when it started
     * @throws InterruptedException when the thread is interrupted while it reads
     */
    public void overlaps(TopicState state) throws InterruptedException {
        if (from == From.CARRIED && summary != null) {
            overlap = summary.get(PageTopic.PASS_AT);
        }
        if ((from == From.CARRIED || from == From.RESUMES) && overlap != null) {
            replaced.addAll(state.releasedSince(overlap, key));
        }
    }

    /**
     * Makes a feed with a restart line keep the paging value its pass started at in every record of the pass, so that
     * a pass that goes on knows where to start over.
     */
    public void keepsStart() {
        keepsStart = true;
    }

    /**
     * The paging value the pass started at, as its records keep it for a feed with a restart line.
     *
     * @return the value, or {@code null} when none is kept
     */
    public Object passStart() {
        return passStart;
    }

    /**
     * Whether the pass starts from what an earlier pass left (an end it reads again, carried values, or a pass that
     * goes on), so that a source may refuse its first request with a restart status.
     *
     * @return whether it does
     */
    public boolean fromEarlierPass() {
        return from == From.END || from == From.CARRIED || from == From.RESUMES;
    }

    /**
     * The new pass that replaces this one after the source refused its first request with a restart status. It skips
     * every position this pass wrote: those an earlier run wrote of a pass that goes on, read back from the topic; a
     * pass this run started wrote none. It starts over from the start of the pass, with its carried values, the time
     * it started and, for an overlapping pass, what the pass before it listed; or, when the refused request was the
     * pass's first, from the start of the feed, without them.
     *
     * @param refused       the status the source refused with
     * @param state         what the run read when it started
     * @param fromPassStart whether it starts from the start of the pass
     * @param now           the time now, for a feed that carries the time its pass started
     * @return the new pass's listing
     * @throws InterruptedException when the thread is interrupted while the replaced pass is read back
     */
    public Listing restart(int refused, TopicState state, boolean fromPassStart,
                           Instant now) throws InterruptedException {
        Listing restarted = new Listing(kind, key, function, values, null, From.RESTART);
        restarted.status = refused;
        restarted.keepsStart = keepsStart;
        if (from == From.RESUMES && summary != null) {
            restarted.since = summary.get(PageTopic.SINCE);
            restarted.replaced.addAll(state.writtenSince(restarted.since));
        }
        if (fromPassStart) {
            restarted.carried.putAll(carried);
            restarted.started = started;
            restarted.overlap = overlap;
            restarted.replaced.addAll(replaced);
        } else if (started != null) {
            restarted.started = now;
        }
        return restarted;
    }

    /**
     * Whether the listing writes a {@code pass} record: a new pass does, one that goes on does not.
     *
     * @return whether it starts a pass
     */
    public boolean startsPass() {
        return from != From.RESUMES;
    }

    /**
     * The paging value a feed's first page has when the feed does not start from its start: the next page of its last
     * page; the page its pass started at, when it kept none; or, after a pass that ended, its last page again, or the
     * page after it when the pass ended at a page without items.
     *
     * @return the value, or {@code null} when the feed starts from its start
     */
    public Object firstPage() {
        if (summary == null) {
            return null;
        }
        if (RecordPosition.PASS.equals(summary.path(AT).asText())) {
            return MarkValues.value(summary.get(START));
        }
        Object next = MarkValues.value(summary.get(NEXT));
        return next != null ? next : MarkValues.value(summary.get(PAGE));
    }

    /**
     * The positions of a page of the listing that are not written again, in the page's order: in its first page, those
     * the topic holds after the key's last record when the pass goes on (its open page), each once, and those the page
     * or list its pass before ended at released (or the entries up to its last one, past {@value #MOST_RELEASED}); in
     * every page, those a replaced pass wrote, or the pass before an overlapping pass listed, each once.
     *
     * @param positions the page's positions, in its order
     * @return the positions skipped
     */
    public synchronized Set<String> skips(List<String> positions) {
        Set<String> skip = new LinkedHashSet<>();
        if (first) {
            first = false;
            upTo.forEach(entry -> skip.addAll(TopicState.upTo(entry, positions)));
            if (!openPage.isEmpty()) {
                positions.stream().filter(position -> position != null && openPage.remove(TopicState.hash(position)))
                        .forEach(skip::add);
                openPage.clear();
            }
            if (released != null) {
                positions.stream().filter(position -> released.contains(TopicState.hash(position)))
                        .forEach(skip::add);
            }
        }
        if (!replaced.isEmpty()) {
            positions.stream().filter(position -> replaced.remove(TopicState.hash(position))).forEach(skip::add);
        }
        return skip;
    }

    /**
     * The {@code pass} record that starts a new pass.
     *
     * @param page a feed's first paging value; none for a list
     * @return the record
     */
    public PageRecord pass(Object page) {
        ObjectNode fields = common();
        fields.put(FROM, from.text());
        if (started != null) {
            fields.put(STARTED, started.toString());
        }
        if (FEED.equals(kind)) {
            fields.set(START, MarkValues.json(page));
            passStart = page;
        }
        if (from == From.RESTART) {
            fields.put(STATUS, status);
        }
        if (!carried.isEmpty()) {
            fields.set(CARRIED, json(carried));
        }
        ObjectNode passSummary = summary(RecordPosition.PASS, fields);
        if (since instanceof ObjectNode replacedSince) {
            // a pass that replaces one starts where that one did: what both wrote is this pass's
            passSummary.set(PageTopic.SINCE, replacedSince.deepCopy());
        }
        if (rereads) {
            passSummary.put(REREAD, true);
        }
        if (this.summary != null) {
            // what the pass before ended at, so that the pass, when it goes on, knows its first page and its last
            for (String field : PAGE_FIELDS) {
                if (this.summary.has(field)) {
                    passSummary.set(field, this.summary.get(field).deepCopy());
                }
            }
        }
        return new PageRecord(RecordPosition.PASS, key, fields, passSummary, null, null, null);
    }

    /**
     * The {@code page} record of a feed's complete page, with the page as the source sent it, or without it when every
     * entry of the page was written before.
     *
     * @param page the page
     * @return the record
     */
    public synchronized PageRecord page(Page page) {
        ObjectNode fields = common();
        fields.set(PAGE, MarkValues.json(page.value()));
        fields.set(NEXT, MarkValues.json(page.ends() ? null : page.next()));
        List<String> positions = page.positions();
        fields.put(LAST, positions.getLast());
        ObjectNode pageSummary = summary(RecordPosition.PAGE, fields);
        release(pageSummary, positions);
        lastPage = pageFields(pageSummary);
        boolean written = page.skipped() >= page.expected();
        return new PageRecord(RecordPosition.PAGE, key, fields, pageSummary,
                written ? null : PAGE, written ? null : page.fetched().body(),
                written ? null : page.fetched().info());
    }

    /**
     * The {@code end} record of a feed whose paging ended: its last page, as the last page record of the pass gave it,
     * and the values the pass carries to the next, read on the page it ended at. That page, when it had no items and so
     * no record of its own, is kept beside the record as the source sent it.
     *
     * @param ending the page the pass ended at
     * @return the record
     */
    public synchronized PageRecord end(Page ending) {
        ObjectNode fields = common();
        if (lastPage == null) {
            fields.putNull(PAGE);
            fields.putNull(NEXT);
        } else {
            fields.setAll(lastPage.deepCopy());
            fields.remove(RELEASED);
        }
        if (!ending.carried().isEmpty()) {
            fields.set(CARRY, json(ending.carried()));
        }
        ObjectNode endSummary = summary(RecordPosition.END, fields);
        if (lastPage != null && lastPage.has(RELEASED)) {
            endSummary.set(RELEASED, lastPage.get(RELEASED).deepCopy());
        }
        boolean empty = ending.expected() == 0 && ending.fetched() != null;
        return new PageRecord(RecordPosition.END, key, fields, endSummary,
                empty ? PAGE : null, empty ? ending.fetched().body() : null, empty ? ending.fetched().info() : null);
    }

    /**
     * The {@code end} record of a list: its last entry, and in the state the hashes of every entry it released.
     *
     * @param positions the positions of the list, in its order
     * @return the record
     */
    public PageRecord end(List<String> positions) {
        ObjectNode fields = common();
        fields.put(LAST, positions.getLast());
        ObjectNode endSummary = summary(RecordPosition.END, fields);
        release(endSummary, positions);
        return new PageRecord(RecordPosition.END, key, fields, endSummary, null, null, null);
    }

    // the hashes of the positions a page or a list released, which only the state keeps; none past MOST_RELEASED. An
    // item whose key finds nothing has no position, and fails when it stores
    private static void release(ObjectNode summary, List<String> positions) {
        if (positions.size() <= MOST_RELEASED) {
            ArrayNode hashes = summary.putArray(RELEASED);
            positions.stream().filter(Objects::nonNull).distinct()
                    .forEach(position -> hashes.add(TopicState.hash(position)));
        }
    }

    private ObjectNode common() {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        fields.put(FUNCTION, function);
        fields.put(VALUES, values);
        return fields;
    }

    private ObjectNode summary(String at, ObjectNode fields) {
        ObjectNode made = JsonNodeFactory.instance.objectNode();
        made.put(KIND, kind);
        made.put(AT, at);
        made.setAll(fields.deepCopy());
        if (!RecordPosition.END.equals(at) && !carried.isEmpty()) {
            made.set(CARRIED, json(carried));
        }
        if (!RecordPosition.END.equals(at) && started != null) {
            made.put(STARTED, started.toString());
        }
        if (!RecordPosition.END.equals(at) && keepsStart && passStart != null) {
            made.set(START, MarkValues.json(passStart));
        }
        if (!RecordPosition.END.equals(at) && overlap != null) {
            made.set(OVERLAP, overlap.deepCopy());
        }
        return made;
    }

    // the fields of a feed's last page as a summary holds them
    private static ObjectNode pageFields(ObjectNode summary) {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        for (String field : PAGE_FIELDS) {
            JsonNode value = summary.get(field);
            if (value != null) {
                fields.set(field, value.deepCopy());
            }
        }
        return fields;
    }
}
