package io.descoped.dc.integration.connector;

import io.descoped.dc.test.connector.CatalogSource;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Made-up walks of the test connector {@code catalog 1} over the catalog of {@link CatalogSource}: a catalog, a text
 * that reads all of it or some shelves and books, with or without pages and files, the places of the run and the
 * checkpoints' settings, and one to three passes, each after changes to the catalog (books added, changed and
 * deleted, shelves added, renamed, removed and started over, books given again on a later page) and each perhaps
 * stopped once, by a publish its store
 * refuses or by the task's limit of entries, after which the catalog may start shelves over before the run that goes
 * on. Each case is made from a {@link SplittableRandom} of its own, of the seed and the case's number.
 * {@link WalkOracle} works out what each pass must write and holds the runs to it.
 */
final class WalkGenerator {

    /**
     * The cases of a run by default.
     */
    static final int WALKS = 200;

    /**
     * The topic of every case.
     */
    static final String TOPIC = "made-up-walks";

    static final String WALKS_PROPERTY = "comparison.walks";
    static final String WALK_PROPERTY = "comparison.walk";
    static final String SEED_PROPERTY = "comparison.seed";

    /**
     * The seed of the cases: {@code -Dcomparison.seed=...}, 1 by default.
     *
     * @return the seed
     */
    static long seed() {
        return Long.getLong(SEED_PROPERTY, 1);
    }

    /**
     * The most bytes of a body, when a case makes it small: books larger are skipped.
     */
    static final int SMALL_BODY = 4096;

    private static final int SHELVES = 6;
    private static final int BOOKS = 10;
    private static final int MOST_SIZE = 6000;

    private WalkGenerator() {
    }

    /**
     * How a pass is stopped.
     */
    enum StopKind {
        /**
         * The store refuses a publish.
         */
        REFUSED,
        /**
         * The task's limit of entries is reached.
         */
        LIMIT
    }

    /**
     * A change of the catalog.
     *
     * @param kind  what changes
     * @param shelf the shelf
     * @param book  the book, or {@code null}
     * @param size  the book's size, or a serial number for a title
     */
    record Change(Kind kind, String shelf, String book, int size) {

        enum Kind {
            BOOK, DELETE, SHELF, REMOVE, EXPIRE, AGAIN
        }

        void apply(CatalogSource catalog) {
            switch (kind) {
                case BOOK -> catalog.book(shelf, book, size);
                case DELETE -> catalog.delete(shelf, book);
                case SHELF -> catalog.shelf(shelf, "Title " + size);
                case REMOVE -> catalog.removeShelf(shelf);
                case EXPIRE -> catalog.expire(shelf);
                case AGAIN -> catalog.again(shelf, book);
            }
        }

        @Override
        public String toString() {
            return switch (kind) {
                case BOOK -> "book " + shelf + "/" + book + " " + size;
                case DELETE -> "delete " + shelf + "/" + book;
                case SHELF -> "shelf " + shelf + " 'Title " + size + "'";
                case REMOVE -> "remove " + shelf;
                case EXPIRE -> "expire " + shelf;
                case AGAIN -> "again " + shelf + "/" + book;
            };
        }
    }

    /**
     * A stop of a pass.
     *
     * @param kind   how
     * @param at     where, as a share of the places the pass asks for
     * @param expire the shelves the catalog starts over before the run that goes on
     */
    record Stop(StopKind kind, double at, List<String> expire) {
    }

    /**
     * A pass.
     *
     * @param before the changes of the catalog before it
     * @param stop   its stop, or {@code null}
     */
    record Pass(List<Change> before, Stop stop) {
    }

    /**
     * A made-up walk.
     *
     * @param number            its number
     * @param pageSize          the books of a page of the catalog
     * @param shelves           the shelves the text names, or {@code null} for all
     * @param books             the books the text names, or {@code null} for all
     * @param pages             whether the pages are read
     * @param files             whether files are stored
     * @param smallBodies       whether the most of a body is {@link #SMALL_BODY}
     * @param threads           the places of the run
     * @param checkpointRecords the walk records between checkpoints, or 0 for the default
     * @param checkpointBytes   the most bytes of a checkpoint's record, or 0 for the default
     * @param jitter            whether the catalog answers a file after a short wait of its own
     * @param passes            the passes
     */
    record WalkCase(int number, int pageSize, List<String> shelves, List<String> books, boolean pages, boolean files,
                    boolean smallBodies, int threads, int checkpointRecords, int checkpointBytes, boolean jitter,
                    List<Pass> passes) {

        /**
         * The text of the case.
         *
         * @return the text
         */
        String text() {
            String shelvesLine = shelves == null ? "all"
                    : shelves.stream().map(id -> "\"" + id + "\"").collect(Collectors.joining(", "));
            return "specification WALK \"A made-up walk\" {\n"
                    + "  uses api 1, catalog 1\n"
                    + "  topic \"" + TOPIC + "\"\n"
                    + "  source \"https://source.test\"\n\n"
                    + "  catalog books {\n"
                    + "    shelves " + shelvesLine + " {\n"
                    + "      books " + (books == null ? "all" : String.join(", ", books)) + "\n"
                    + (pages ? "      pages\n" : "")
                    + "    }\n"
                    + "    files " + (files ? "up to 1 MB" : "none") + "\n"
                    + "  }\n"
                    + "}\n";
        }

        /**
         * The case for a message.
         *
         * @return the text
         */
        String describe() {
            StringBuilder text = new StringBuilder("walk " + number + ": page size " + pageSize + ", threads "
                    + threads + ", checkpoints " + checkpointRecords + "/" + checkpointBytes + ", small bodies "
                    + smallBodies + ", jitter " + jitter + "\n" + text());
            for (int pass = 0; pass < passes.size(); pass++) {
                text.append("pass ").append(pass + 1).append(": ").append(passes.get(pass).before());
                if (passes.get(pass).stop() != null) {
                    text.append(", stop ").append(passes.get(pass).stop());
                }
                text.append('\n');
            }
            return text.toString();
        }
    }

    /**
     * The numbers of the cases a run makes: {@code -Dcomparison.walk=...} one, {@code -Dcomparison.walks=...} more.
     *
     * @return the numbers
     */
    static List<Integer> numbers() {
        Integer only = Integer.getInteger(WALK_PROPERTY);
        if (only != null) {
            return List.of(only);
        }
        return IntStream.range(0, Integer.getInteger(WALKS_PROPERTY, WALKS)).boxed().toList();
    }

    /**
     * Makes a case.
     *
     * @param seed   the seed
     * @param number the case's number
     * @return the case
     */
    static WalkCase generate(long seed, int number) {
        SplittableRandom random = new SplittableRandom((seed * 0x9E3779B97F4A7C15L + number) ^ 0x5851F42D4C957F2DL);
        CatalogSource scratch = new CatalogSource();
        int serial = 0;
        List<Change> initial = new ArrayList<>();
        int shelves = 1 + random.nextInt(3);
        for (int i = 0; i < shelves; i++) {
            String shelf = unusedShelf(scratch, random);
            initial.add(apply(scratch, new Change(Change.Kind.SHELF, shelf, null, serial++)));
            int books = random.nextInt(6);
            for (int b = 0; b < books; b++) {
                String book = book(random);
                initial.add(apply(scratch, new Change(Change.Kind.BOOK, shelf, book, size(random))));
                if (random.nextInt(4) == 0) {
                    initial.add(apply(scratch, new Change(Change.Kind.AGAIN, shelf, book, 0)));
                }
            }
        }
        List<Pass> passes = new ArrayList<>();
        int count = 1 + random.nextInt(3);
        for (int pass = 0; pass < count; pass++) {
            List<Change> before = pass == 0 ? initial : new ArrayList<>();
            if (pass > 0) {
                int changes = 1 + random.nextInt(4);
                for (int i = 0; i < changes; i++) {
                    Change change = change(scratch, random, serial++);
                    if (change != null) {
                        before.add(apply(scratch, change));
                    }
                }
            }
            Stop stop = null;
            if (random.nextInt(2) == 0) {
                List<String> expire = new ArrayList<>();
                if (random.nextInt(10) < 4 && !scratch.shelves().isEmpty()) {
                    List<String> ids = scratch.shelves();
                    expire.add(ids.get(random.nextInt(ids.size())));
                    expire.forEach(scratch::expire);
                }
                stop = new Stop(random.nextInt(10) < 7 ? StopKind.REFUSED : StopKind.LIMIT, random.nextDouble(),
                        List.copyOf(expire));
            }
            passes.add(new Pass(List.copyOf(before), stop));
        }
        List<String> wantedShelves = null;
        if (random.nextInt(4) == 0) {
            wantedShelves = new ArrayList<>();
            for (int i = 0; i < SHELVES; i++) {
                if (random.nextBoolean()) {
                    wantedShelves.add("s" + i);
                }
            }
            if (wantedShelves.isEmpty()) {
                wantedShelves.add("s" + random.nextInt(SHELVES));
            }
        }
        List<String> wantedBooks = null;
        if (random.nextInt(5) == 0) {
            wantedBooks = new ArrayList<>();
            for (int i = 0; i < BOOKS; i++) {
                if (random.nextInt(3) > 0) {
                    wantedBooks.add(String.format("b%02d", i));
                }
            }
            if (wantedBooks.isEmpty()) {
                wantedBooks.add("b00");
            }
        }
        return new WalkCase(number, 1 + random.nextInt(3), wantedShelves, wantedBooks, random.nextBoolean(),
                random.nextInt(10) >= 3, random.nextInt(10) < 3, 1 + random.nextInt(4),
                random.nextBoolean() ? 0 : 1 + random.nextInt(4), random.nextBoolean() ? 0 : 10 + random.nextInt(190),
                random.nextInt(10) < 3, List.copyOf(passes));
    }

    private static Change apply(CatalogSource scratch, Change change) {
        change.apply(scratch);
        return change;
    }

    // a change the catalog can take now, or null
    private static Change change(CatalogSource scratch, SplittableRandom random, int serial) {
        List<String> shelves = scratch.shelves();
        int kind = random.nextInt(23);
        if (shelves.isEmpty() || kind < 2) {
            String shelf = unusedShelf(scratch, random);
            return shelf == null ? null : new Change(Change.Kind.SHELF, shelf, null, serial);
        }
        String shelf = shelves.get(random.nextInt(shelves.size()));
        List<String> live = scratch.books(shelf).stream().map(book -> book.substring(0, book.indexOf(':'))).toList();
        if (kind < 12) {
            return new Change(Change.Kind.BOOK, shelf, book(random), size(random));
        }
        if (kind < 16) {
            return live.isEmpty() ? new Change(Change.Kind.BOOK, shelf, book(random), size(random))
                    : new Change(Change.Kind.DELETE, shelf, live.get(random.nextInt(live.size())), 0);
        }
        if (kind < 18) {
            return new Change(Change.Kind.SHELF, shelf, null, serial);
        }
        if (kind < 19) {
            return new Change(Change.Kind.EXPIRE, shelf, null, 0);
        }
        if (kind < 20 || live.isEmpty()) {
            return new Change(Change.Kind.REMOVE, shelf, null, 0);
        }
        return new Change(Change.Kind.AGAIN, shelf, live.get(random.nextInt(live.size())), 0);
    }

    // a shelf the catalog never had: a shelf removed is not added again, so its title is never one it had
    private static String unusedShelf(CatalogSource scratch, SplittableRandom random) {
        List<String> free = new ArrayList<>();
        for (int i = 0; i < SHELVES; i++) {
            if (!scratch.everHad("s" + i)) {
                free.add("s" + i);
            }
        }
        return free.isEmpty() ? null : free.get(random.nextInt(free.size()));
    }

    private static String book(SplittableRandom random) {
        return String.format("b%02d", random.nextInt(BOOKS));
    }

    private static int size(SplittableRandom random) {
        return random.nextInt(MOST_SIZE + 1);
    }
}
