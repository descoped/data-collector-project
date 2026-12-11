package io.descoped.dc.samples.connector;

import io.descoped.dc.api.content.MetadataContent;
import io.descoped.dc.samples.connector.WalkGenerator.Pass;
import io.descoped.dc.samples.connector.WalkGenerator.Stop;
import io.descoped.dc.samples.connector.WalkGenerator.StopKind;
import io.descoped.dc.samples.connector.WalkGenerator.WalkCase;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.test.connector.CatalogSource;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.engine.CaseEngine;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The reference of a made-up walk ({@link WalkGenerator}): what each pass of the catalog's walk must write, worked out
 * on one thread from the catalog's state alone (read through its queries, never over HTTP) and the rules of a walk's
 * run, and the runs on the engine it holds to it, message for message.
 * <ul>
 * <li>A pass writes each shelf the text names, sorted by id: its record when the shelf is new or renamed, then its
 * books, all of them in the first pass, those changed since in a later pass, page by page; then a record for each
 * shelf the catalog no longer lists.</li>
 * <li>A position the walk asks for again in a pass, a book the catalog gives on a later page too or one a shelf
 * started over lists again, is written once: at its first place, in the run or a run before it in the pass.</li>
 * <li>A shelf whose link the catalog refuses, started over, is listed again from its start.</li>
 * <li>A run stopped by a refused publish writes the pass up to that position; one stopped by the task's limit at most
 * the places before the limit, in order. The run after goes on from the last commit before the stop and writes no
 * position again that the pass wrote: so the pass, across its runs, writes each position once and the
 * same stream as one run, but where a shelf was started over between them.</li>
 * <li>Each message holds what its book's line asks: the book, its content or a record that it was skipped, its
 * pages.</li>
 * </ul>
 * Each pass runs on as many places as the case says, with its own settings of checkpoints, so the pass after reads its
 * state from checkpoints of any size.
 */
final class WalkOracle {

    private WalkOracle() {
    }

    /**
     * What the cases a run made covered: so a change of the generator that stops covering one is seen.
     */
    static final class Coverage {
        int refused;
        int limited;
        int restartedAfterStop;
        int restartedBetweenPasses;
        int laterPasses;
        int repeatedWithAStop;

        @Override
        public String toString() {
            return "refused " + refused + ", limited " + limited + ", restarted after a stop " + restartedAfterStop
                    + ", restarted between passes " + restartedBetweenPasses + ", later passes " + laterPasses
                    + ", a position given again in a pass stopped " + repeatedWithAStop;
        }
    }

    // a link of the catalog: a listing from the start (upto null: now), or the changes since a change
    private record Link(boolean changes, long since, Long upto, int page) {
        static final Link START = new Link(false, 0, null, 0);
    }

    // a shelf's part of the walk's state, as the walk keeps it
    private record Part(long pass, String title, boolean ended, Link link) {
    }

    // a book of a page
    private record Book(String id, long version, int size, boolean deleted) {
    }

    // a page of the catalog
    private record Page(List<Book> books, Link next, Link cursor) {
    }

    // a place a run writes: its position and its content keys
    record Place(String position, Set<String> keys) {
        @Override
        public String toString() {
            return position + keys;
        }
    }

    // the stop of a run: the places it asked for reached the cut
    private static final class Cut extends RuntimeException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;

        Cut() {
            super(null, null, false, false);
        }
    }

    // one run of the walk on the model, from the parts it starts with
    private static final class Run {
        private final WalkCase walkCase;
        private final CatalogSource catalog;
        private final long pass;
        private final int cut;
        private final TreeMap<String, Part> parts;
        private final Set<String> skip;
        private final Set<String> askedInRun = new HashSet<>();
        private final List<String> passStream;
        private final List<String> batch = new ArrayList<>();
        final List<String> asked = new ArrayList<>();
        final List<Place> written = new ArrayList<>();
        int lastCommitAsked;
        int restarts;
        int repeats;
        boolean failed;

        Run(WalkCase walkCase, CatalogSource catalog, long pass, TreeMap<String, Part> parts, Set<String> skip,
            List<String> passStream, int cut) {
            this.walkCase = walkCase;
            this.catalog = catalog;
            this.pass = pass;
            this.cut = cut;
            this.parts = new TreeMap<>(parts);
            this.skip = new HashSet<>(skip);
            this.passStream = new ArrayList<>(passStream);
        }

        Run run() {
            try {
                walk();
            } catch (Cut _) {
                // the run stopped
            }
            return this;
        }

        private void walk() {
            TreeSet<String> listed = new TreeSet<>();
            for (String shelf : catalog.shelves()) {
                if (walkCase.shelves() == null || walkCase.shelves().contains(shelf)) {
                    listed.add(shelf);
                }
            }
            for (String shelf : listed) {
                shelf(shelf);
                if (failed) {
                    return;
                }
            }
            for (String shelf : new ArrayList<>(parts.keySet())) {
                if (!listed.contains(shelf)) {
                    expect("shelf:" + shelf + ":gone:" + pass, Set.of("gone"));
                    parts.remove(shelf);
                    commit();
                }
            }
        }

        private void shelf(String shelf) {
            Part part = parts.get(shelf);
            boolean inPass = part != null && part.pass() == pass;
            if (inPass && part.ended()) {
                return;
            }
            Link link = part == null ? Link.START : part.link();
            String title = catalog.title(shelf);
            if (part == null || !title.equals(part.title())) {
                expect("shelf:" + shelf + ":" + hash(shelf, title), Set.of("shelf"));
            }
            boolean restarted = false;
            while (true) {
                Page page = list(shelf, link);
                if (page == null) {
                    if (restarted) {
                        failed = true;
                        return;
                    }
                    restarted = true;
                    restarts++;
                    link = Link.START;
                    continue;
                }
                for (Book book : page.books()) {
                    if (walkCase.books() == null || walkCase.books().contains(book.id())) {
                        expect("book:" + shelf + "/" + book.id() + ":"
                                + (book.deleted() ? "deleted:" + pass : String.valueOf(book.version())), keys(book));
                    }
                }
                boolean ended = page.next() == null;
                parts.put(shelf, new Part(pass, title, ended, ended ? page.cursor() : page.next()));
                commit();
                if (ended) {
                    return;
                }
                link = page.next();
            }
        }

        // the hash of a shelf as the catalog lists it, which its record's position holds: 16 hex digits of SHA-256
        private static String hash(String shelf, String title) {
            String listed = "{\"id\":\"" + shelf + "\",\"title\":\"" + title + "\"}";
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256").digest(listed.getBytes(StandardCharsets.UTF_8));
                return HexFormat.of().formatHex(digest, 0, 8);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        private Set<String> keys(Book book) {
            Set<String> keys = new TreeSet<>(Set.of("book"));
            if (book.deleted()) {
                return keys;
            }
            if (walkCase.files()) {
                keys.add(walkCase.smallBodies() && book.size() > WalkGenerator.SMALL_BODY ? "content-skipped"
                        : "content");
            }
            if (walkCase.pages()) {
                keys.add("pages");
            }
            return keys;
        }

        // a place: none for a position the run asked for before in the pass, which dc writes once; one that an
        // earlier run of the pass wrote is asked for and not written
        private void expect(String position, Set<String> keys) {
            if (askedInRun.contains(position)) {
                repeats++;
                return;
            }
            if (asked.size() == cut) {
                throw new Cut();
            }
            asked.add(position);
            askedInRun.add(position);
            batch.add(position);
            if (!skip.contains(position)) {
                written.add(new Place(position, keys));
                passStream.add(position);
            }
        }

        private void commit() {
            batch.clear();
            lastCommitAsked = asked.size();
        }

        // a page of the catalog, or null when it refuses the link, as the catalog answers it
        private Page list(String shelf, Link link) {
            List<String> given;
            long upto;
            if (!link.changes()) {
                if (link.upto() != null && catalog.expiredAfter(shelf, link.upto())) {
                    return null;
                }
                upto = link.upto() == null ? catalog.changes() : link.upto();
                given = catalog.books(shelf);
            } else {
                if (catalog.expiredAfter(shelf, link.since())
                        || link.upto() != null && catalog.expiredAfter(shelf, link.upto())) {
                    return null;
                }
                upto = link.upto() == null ? catalog.changes() : link.upto();
                given = catalog.changedAfter(shelf, link.since());
            }
            List<Book> all = new ArrayList<>();
            for (String book : given) {
                String[] fields = book.split(":");
                all.add(fields[1].equals("deleted") ? new Book(fields[0], 0, 0, true)
                        : new Book(fields[0], Long.parseLong(fields[1]), Integer.parseInt(fields[2]), false));
            }
            int size = walkCase.pageSize();
            int from = Math.min(link.page() * size, all.size());
            int to = Math.min(from + size, all.size());
            Link next = to < all.size() ? new Link(link.changes(), link.since(), upto, link.page() + 1) : null;
            return new Page(all.subList(from, to), next, new Link(true, upto, null, 0));
        }
    }

    /**
     * Runs a case on the engine, pass by pass, and gives what its runs break of the reference.
     *
     * @param testServer the test server
     * @param walkCase   the case
     * @param coverage   what the case covers is counted here
     * @return each difference, as text; empty when the runs are the reference's
     * @throws InterruptedException when the test is interrupted
     */
    static List<String> broken(TestUriResolver testServer, WalkCase walkCase, Coverage coverage)
            throws InterruptedException {
        List<String> broken = new ArrayList<>();
        String topic = WalkGenerator.TOPIC;
        String text = walkCase.text();
        CatalogSource catalog = new CatalogSource().pageSize(walkCase.pageSize());
        TreeMap<String, Part> parts = new TreeMap<>();
        List<Place> expected = new ArrayList<>();
        AtomicReference<Integer> limit = new AtomicReference<>();
        try (ConnectorCase engineCase = ConnectorCase.of(testServer)) {
            CaseEngine.worker(engineCase, builder -> {
                if (limit.get() != null) {
                    builder.stopAtNumberOfIterations(limit.get());
                }
            });
            engineCase.configure("data.collector.worker.threads", String.valueOf(walkCase.threads()));
            if (walkCase.checkpointRecords() > 0) {
                engineCase.configure("data.collector.walk.checkpoint-records",
                        String.valueOf(walkCase.checkpointRecords()));
            }
            if (walkCase.checkpointBytes() > 0) {
                engineCase.configure("data.collector.walk.checkpoint-bytes",
                        String.valueOf(walkCase.checkpointBytes()));
            }
            if (walkCase.smallBodies()) {
                engineCase.configure("data.collector.http.max-body-bytes", String.valueOf(WalkGenerator.SMALL_BODY));
            }
            engineCase.source().script(request -> {
                var answer = catalog.answer(request);
                return walkCase.jitter() && request.path().endsWith("/content")
                        ? answer.after(Duration.ofMillis(request.path().hashCode() & 3)) : answer;
            });
            for (int index = 0; index < walkCase.passes().size(); index++) {
                long pass = index + 1;
                Pass passCase = walkCase.passes().get(index);
                passCase.before().forEach(change -> change.apply(catalog));
                Run whole = new Run(walkCase, catalog, pass, parts, Set.of(), List.of(), -1).run();
                coverage.laterPasses += pass > 1 ? 1 : 0;
                coverage.restartedBetweenPasses += whole.restarts > 0 ? 1 : 0;
                if (whole.failed) {
                    broken.add("pass " + pass + ": the reference fails, a shelf started over twice in one run");
                    return broken;
                }
                Stop stop = passCase.stop();
                List<Place> passStream;
                if (stop == null || whole.asked.isEmpty()) {
                    Ending ending = engineCase.run(text);
                    check(broken, ending.status() == RunStatus.COMPLETED, "pass " + pass + " completes: "
                            + ending.status() + " " + ending.causes());
                    passStream = whole.written;
                    parts = whole.parts;
                    if (stop != null) {
                        stop.expire().forEach(catalog::expire);
                        stop = null;
                    }
                } else {
                    int cut = (int) (stop.at() * whole.asked.size());
                    // a limit of n lets the walk ask for n places, and one of 0 is none: a stop by the limit is after
                    // the first place, and one the pass has but one place for is a refused publish
                    if (stop.kind() == StopKind.LIMIT && cut == 0) {
                        stop = whole.asked.size() > 1 ? new Stop(StopKind.LIMIT, stop.at(), stop.expire())
                                : new Stop(StopKind.REFUSED, stop.at(), stop.expire());
                        cut = stop.kind() == StopKind.LIMIT ? 1 : 0;
                    }
                    Run stopped = new Run(walkCase, catalog, pass, parts, Set.of(), List.of(), cut).run();
                    int before = engineCase.positions(topic).size();
                    Ending ending;
                    if (stop.kind() == StopKind.REFUSED) {
                        ending = engineCase.run(text, RefusingContentStore.refusingFrom(engineCase.store(), topic,
                                whole.asked.get(cut)));
                        check(broken, ending.status() == RunStatus.FAILED, "pass " + pass + " stopped at "
                                + whole.asked.get(cut) + " fails: " + ending.status() + " " + ending.causes());
                    } else {
                        limit.set(cut);
                        ending = engineCase.run(text);
                        limit.set(null);
                        check(broken, ending.status() == RunStatus.COMPLETED, "pass " + pass + " stopped by the"
                                + " limit before " + whole.asked.get(cut) + " completes: " + ending.status() + " "
                                + ending.causes());
                    }
                    List<String> all = engineCase.positions(topic);
                    List<String> written = all.subList(before, all.size());
                    List<String> upTo = stopped.asked;
                    boolean prefix = stop.kind() == StopKind.REFUSED ? written.equals(upTo)
                            : written.size() <= upTo.size() && written.equals(upTo.subList(0, written.size()))
                            && written.size() >= stopped.lastCommitAsked;
                    check(broken, prefix, "pass " + pass + " stopped by " + stop.kind() + " writes " + upTo
                            + (stop.kind() == StopKind.LIMIT ? " or a part of it after its last commit" : "") + ": "
                            + written);
                    if (!prefix) {
                        return broken;
                    }
                    stop.expire().forEach(catalog::expire);
                    Run resumed = new Run(walkCase, catalog, pass, stopped.parts, new HashSet<>(written), written,
                            -1).run();
                    coverage.refused += stop.kind() == StopKind.REFUSED ? 1 : 0;
                    coverage.limited += stop.kind() == StopKind.LIMIT ? 1 : 0;
                    coverage.restartedAfterStop += resumed.restarts > stopped.restarts ? 1 : 0;
                    coverage.repeatedWithAStop += whole.repeats > 0 ? 1 : 0;
                    if (resumed.failed) {
                        broken.add("pass " + pass + ": the reference fails, a shelf started over twice in one run");
                        return broken;
                    }
                    Ending again = engineCase.run(text);
                    check(broken, again.status() == RunStatus.COMPLETED, "pass " + pass + " goes on and completes: "
                            + again.status() + " " + again.causes());
                    passStream = new ArrayList<>(stopped.written.subList(0, written.size()));
                    passStream.addAll(resumed.written);
                    parts = resumed.parts;
                }
                List<String> positions = passStream.stream().map(Place::position).toList();
                check(broken, new HashSet<>(positions).size() == positions.size(), "pass " + pass
                        + " writes each position once: " + positions);
                expected.addAll(passStream);
                List<Place> actual = places(engineCase.messages(topic));
                if (!expected.equals(actual)) {
                    broken.add("after pass " + pass + (stop == null ? "" : " stopped " + stop) + " the stream is "
                            + expected + ": " + actual);
                    return broken;
                }
            }
        }
        return broken;
    }

    private static List<Place> places(List<Message> messages) {
        List<Place> places = new ArrayList<>();
        for (Message message : messages) {
            Set<String> keys = new TreeSet<>(message.contents().keySet());
            keys.remove(MetadataContent.CONTENT_KEY);
            places.add(new Place(message.position(), keys));
        }
        return places;
    }

    private static void check(List<String> broken, boolean holds, String what) {
        if (!holds) {
            broken.add(what);
        }
    }
}
