package io.descoped.dc.connector.sharepoint.graph;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkFailedException;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A part of the walk read by a delta of Graph's, a drive's ({@code driveItem: delta}) or a list's
 * ({@code listItem: delta}): page by page, each page a batch committed with the part's next link, or at the last page
 * its delta link, which the next pass starts from.
 * <ul>
 * <li>The state of the part: {@code pass}, {@code link}, {@code ended} (whether the link is a delta link) and
 * {@code since}, when the pass of the link began, by Graph's clock (the {@code Date} of its first answer). A part this
 * pass ended is passed over; one in this pass goes on at its link; one of an earlier pass asks for the changes since
 * its delta link; one with no link lists from its start.</li>
 * <li>Beside them the state keeps what the site's batch wrote of the drive or list ({@link #described}): the
 * {@code hash} of its record and its {@code site}, which each commit of the delta carries on. A part with these and
 * no link is a drive or a list whose record was written and whose delta was not begun.</li>
 * <li>A delta link Graph answers {@code 410} is asked again from a time, ten minutes before {@code since}, when the
 * delta takes a time (a drive's: "only supported on OneDrive for Business and SharePoint"); when that is refused too,
 * or the delta takes no time (a list's), the part is listed again from its start ({@code sharepoint.resync}). A second
 * in a run fails the walk. Graph's {@code Location} is never followed.</li>
 * <li>A drive's delta read for permissions ({@link #mode}, {@link #header}) keeps the level in its state: a delta link
 * made for fewer permissions than the text asks for now is not used, and the part is listed again from its start
 * ({@code sharepoint.reread}).</li>
 * </ul>
 */
public final class DeltaPart {

    private static final List<String> KEPT = List.of("hash", "site", "perm", "sweep");
    // the levels of permissions a delta link was made for, from the least: a level above the link's lists the part again
    private static final List<String> LEVELS = List.of("libraries", "files");
    private static final Duration BEFORE_SINCE = Duration.ofMinutes(10);
    private static final String SINCE = "since";

    /**
     * What the walk does with a page of the delta, before dc commits it.
     */
    @FunctionalInterface
    public interface Pages {
        /**
         * Asks for the places of the page's elements, in the page's order.
         *
         * @param page the answer
         * @param json its JSON
         * @throws InterruptedException when the run was stopped
         */
        void page(Answer page, JsonNode json) throws InterruptedException;
    }

    private final Graph graph;
    private final WalkContext context;
    private final String part;
    private final String start;
    private final long pass;
    private final boolean times;
    private final String what;
    // what the site's batch wrote in the part, which every state the delta writes keeps
    private final ObjectNode kept = Graph.object();
    // the headers of every request of the delta, and of those that read changes only
    private final Map<String, String> headers = new LinkedHashMap<>();
    private final Map<String, String> changeHeaders = new LinkedHashMap<>();
    private String mode;
    private boolean whole;
    private Instant changedAfter;

    /**
     * A part read by its delta.
     *
     * @param graph Graph
     * @param part  the part's key
     * @param start the path of the delta's start, such as {@code /drives/{id}/root/delta}
     * @param pass  the pass
     * @param times whether the delta takes a time ({@code token=<ISO 8601>})
     * @param what  what is read, for a failure: {@code a drive's delta}
     */
    public DeltaPart(Graph graph, String part, String start, long pass, boolean times, String what) {
        this.graph = graph;
        this.context = graph.context();
        this.part = part;
        this.start = start;
        this.pass = pass;
        this.times = times;
        this.what = what;
    }

    /**
     * A header every request of the delta carries, its first and each next link.
     *
     * @param name  the name
     * @param value the value
     * @return this part
     */
    public DeltaPart header(String name, String value) {
        headers.put(name, value);
        return this;
    }

    /**
     * A header the requests of a delta that reads changes carry, and those that list the part from its start do not.
     *
     * @param name  the name
     * @param value the value
     * @return this part
     */
    public DeltaPart headerForChanges(String name, String value) {
        changeHeaders.put(name, value);
        return this;
    }

    /**
     * The level of permissions the delta is read for: kept in the part's state, so that a delta link made for less is
     * not used for more ({@code sharepoint.reread}: the part is listed again from its start).
     *
     * @param level {@code libraries} or {@code files}; {@code null} for none, which the state keeps nothing of
     * @return this part
     */
    public DeltaPart mode(String level) {
        this.mode = level;
        return this;
    }

    /**
     * Keeps a field in the part's state with each commit, from the commit of the page being handled: what the walk learns of the part while it
     * reads its pages and a pass that goes on needs.
     *
     * @param field the field
     * @param value its value
     */
    public void keep(String field, long value) {
        kept.put(field, value);
    }

    /**
     * Whether this pass lists the part from its start, and not the changes since an earlier pass: also after a
     * restart. Known once {@link #walk} gives its first page.
     *
     * @return whether it does
     */
    public boolean whole() {
        return whole;
    }

    /**
     * When the pass whose changes this pass reads began, by Graph's clock: what changed after it is new to this pass.
     * {@code null} when the pass lists the part from its start, or the time is not known.
     *
     * @return the time, or {@code null}
     */
    public Instant changedAfter() {
        return changedAfter;
    }

    /**
     * Reads the part's delta to its end in this pass, or not at all when this pass ended it.
     *
     * @param pages what the walk does with each page
     * @throws InterruptedException when the run was stopped
     */
    public void walk(Pages pages) throws InterruptedException {
        JsonNode state = state();
        boolean inPass = state != null && state.path("pass").asLong() == pass;
        if (inPass && state.path("ended").asBoolean()) {
            return;
        }
        Course course = new Course(state == null ? start : state.path("link").asText(start), state != null && !inPass,
                inPass ? Graph.text(state, SINCE) : null);
        String sinceBefore = state == null ? null : Graph.text(state, SINCE);
        // a part in this pass goes on as it began: from its start when it has no since of an earlier pass in it
        whole = state == null || inPass && state.path("whole").asBoolean();
        String after = inPass ? Graph.text(state, "after") : sinceBefore;
        changedAfter = whole ? null : instant(after);
        read(pages, course, sinceBefore);
    }

    // the part's delta state, with what is kept of it; null when it has none, or none that serves the permissions the
    // text asks for now
    private JsonNode state() {
        JsonNode held = context.state().part(part).map(Graph::json).orElse(null);
        for (String field : KEPT) {
            if (held != null && held.has(field)) {
                kept.set(field, held.get(field));
            }
        }
        // a part with no link has no delta state yet
        JsonNode state = held != null && held.has("link") ? held : null;
        if (mode == null) {
            kept.remove("perm");
            return state;
        }
        kept.put("perm", mode);
        // a delta link made for fewer permissions says nothing of the sharing it was not asked for
        if (state != null && rank(mode) > rank(Graph.text(state, "perm"))) {
            context.restarted(part, Codes.REREAD);
            return null;
        }
        return state;
    }

    // the pages of the delta from where the course stands, each committed, to the delta link that ends it
    private void read(Pages pages, Course course, String sinceBefore) throws InterruptedException {
        while (true) {
            Answer page = graph.send(ask(course.url));
            if (page.status() == 410) {
                course.resync(page, sinceBefore);
                continue;
            }
            if (page.status() != 200) {
                throw Graph.failed(Codes.REFUSED, "a page of " + what, page);
            }
            if (course.since == null) {
                course.since = page.header("Date").map(DeltaPart::date).orElse(null);
            }
            JsonNode json = Graph.json(page);
            pages.page(page, json);
            String next = Graph.text(json, Graph.NEXT_LINK);
            String delta = Graph.text(json, Graph.DELTA_LINK);
            if (next == null && delta == null) {
                throw new WalkFailedException(Codes.NO_LINK + ": a page of " + what + " has neither a next link"
                        + " nor a delta link");
            }
            context.commit(PartChanges.none().put(part, progress(next, delta, course.since).toString()));
            if (next == null) {
                return;
            }
            course.url = next;
        }
    }

    private static int rank(String level) {
        return level == null ? -1 : LEVELS.indexOf(level);
    }

    private Ask ask(String url) {
        Ask ask = Ask.get(url);
        for (Map.Entry<String, String> header : headers.entrySet()) {
            ask = ask.header(header.getKey(), header.getValue());
        }
        if (!whole) {
            for (Map.Entry<String, String> header : changeHeaders.entrySet()) {
                ask = ask.header(header.getKey(), header.getValue());
            }
        }
        return ask;
    }

    // where the part stands after a page: its link, whether it ended, and what a pass that goes on needs to read
    private ObjectNode progress(String next, String delta, String since) {
        ObjectNode now = kept.deepCopy();
        now.put("pass", pass);
        now.put("link", next != null ? next : delta);
        now.put("ended", next == null);
        if (since != null) {
            now.put(SINCE, since);
        }
        if (next != null) {
            // what a pass that goes on needs to read as this one began
            now.put("whole", whole);
            if (changedAfter != null) {
                now.put("after", DateTimeFormatter.ISO_INSTANT.format(changedAfter));
            }
        }
        return now;
    }

    // where the walk of the part is: the page it asks for, whether it began from a delta link, the time its pages say,
    // and what it has tried since a delta link of an earlier pass was refused
    private final class Course {
        private String url;
        private boolean fromDeltaLink;
        private String since;
        private boolean triedTime;
        private boolean restarted;

        Course(String url, boolean fromDeltaLink, String since) {
            this.url = url;
            this.fromDeltaLink = fromDeltaLink;
            this.since = since;
        }

        // a 410: the delta link is no longer good. A delta that takes a time is asked once for the changes since the
        // earlier pass began; else, or when that is refused too, the part is listed again from its start, once
        void resync(Answer page, String sinceBefore) {
            Instant time = instant(sinceBefore);
            if (times && fromDeltaLink && !triedTime && time != null) {
                url = start + "?token=" + DateTimeFormatter.ISO_INSTANT.format(time.minus(BEFORE_SINCE));
                triedTime = true;
                return;
            }
            if (restarted) {
                throw Graph.failed(Codes.RESYNC, what + ", listed again from its start,", page);
            }
            context.restarted(part, Codes.RESYNC);
            restarted = true;
            fromDeltaLink = false;
            whole = true;
            changedAfter = null;
            since = null;
            url = start;
        }
    }

    // an HTTP date as an instant in ISO 8601, or null
    private static String date(String header) {
        try {
            return DateTimeFormatter.ISO_INSTANT.format(ZonedDateTime.parse(header,
                    DateTimeFormatter.RFC_1123_DATE_TIME).toInstant());
        } catch (DateTimeParseException _) {
            return null;
        }
    }

    /**
     * The state of a drive's or a list's part with the hash of its record and its site, as the site's batch writes it:
     * the delta's own fields, when it has any, are kept.
     *
     * @param state the part's state, when it has one
     * @param hash  the hash of the record
     * @param site  the site's id
     * @return the new state, JSON
     */
    public static String described(Optional<String> state, String hash, String site) {
        JsonNode before = state.map(Graph::json).orElse(null);
        ObjectNode now = before instanceof ObjectNode object ? object.deepCopy() : Graph.object();
        now.put("hash", hash);
        now.put("site", site);
        return now.toString();
    }

    /**
     * The hash of the record a part's state keeps.
     *
     * @param state the part's state, when it has one
     * @return the hash, or {@code null} when it has none
     */
    public static String hashOf(Optional<String> state) {
        return state.map(Graph::json).map(json -> Graph.text(json, "hash")).orElse(null);
    }

    /**
     * The site a part's state keeps.
     *
     * @param state the part's state
     * @return the site's id, or {@code null} when it has none
     */
    public static String siteOf(JsonNode state) {
        return Graph.text(state, "site");
    }

    /**
     * An instant in ISO 8601, or {@code null}.
     *
     * @param iso the text, or {@code null}
     * @return the instant, or {@code null} when it is none
     */
    public static Instant instant(String iso) {
        if (iso == null) {
            return null;
        }
        try {
            return Instant.parse(iso);
        } catch (DateTimeParseException _) {
            return null;
        }
    }
}
