package io.descoped.dc.core;

import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Made-up cases of a specification with more than one listing, each a hand-over the stream must keep its guarantees
 * across: a list then a call to a feed, two lists, two feeds in sequence, a feed whose job the start creates again
 * with a new id each run, and a feed that carries a delta from one pass to the next. Each case is made from a {@link SplittableRandom} of its own, of the seed and the case's
 * number, apart from the random of {@link CaseGenerator}, so the made-up cases it makes stay as they are.
 * <p>
 * In some cases the two listings' positions are the same numbers, as two resources keyed by a numeric id have. A case
 * is run three times on one topic ({@link ListingOracle}): once with a fault, a publish its store refuses at one
 * position of the stream (or none), in some cases once more with a second fault later in the same listing, then again
 * without one, and once more after the source has grown: each
 * listing gains an entry on its last page, after its last entry, before its first, or in place of its last
 * ({@link Growth}); a carried delta gives that entry alone.
 */
final class ListingGenerator {

    /**
     * The cases of a run by default.
     */
    static final int LISTINGS = 200;

    /**
     * The topic of every case.
     */
    static final String TOPIC = "made-up-listings";

    static final String LISTINGS_PROPERTY = "engine.listings";
    static final String LISTING_PROPERTY = "engine.listing";

    /**
     * The shapes of a case.
     */
    enum Shape {
        /**
         * A list, then a feed its function calls after its items.
         */
        LIST_THEN_FEED,
        /**
         * Two lists, called one after the other.
         */
        TWO_LISTS,
        /**
         * Two feeds, called one after the other.
         */
        TWO_FEEDS,
        /**
         * A start that creates a job, a new id each time, and a feed of the job's batches.
         */
        NEW_ID,
        /**
         * A feed whose last page gives a delta, which it carries: the next pass asks the delta alone, which gives what
         * the source gained since and the next delta.
         */
        CARRIED
    }

    /**
     * How a listing's last page grows.
     */
    enum Growth {
        /**
         * It gains an entry after its last one.
         */
        AT_END,
        /**
         * It gains an entry before its first one, as a source that gives its newest first does.
         */
        AT_FRONT,
        /**
         * Its last entry is gone, and an entry is gained in its place.
         */
        LAST_REPLACED
    }

    /**
     * A made-up case.
     *
     * @param number    its number
     * @param shape     its shape
     * @param pages     the entries of each page of each listing, by listing: a list has one page
     * @param fault     the index in the stream of the position whose publish the first run's store refuses, or -1 for
     *                  none: the first index of that position, which a store refuses at its first publish
     * @param readAhead the task's read-ahead
     * @param growth    how each listing's last page grows
     * @param shared    whether the listings' positions are the same numbers, as two resources keyed by a numeric id
     *                  have, rather than each listing's own
     * @param again     the index in the stream, after the fault and in its page or its listing, of the position whose
     *                  publish the run after it refuses too, or -1 for none: that listing stops twice in one pass
     */
    record ListingCase(int number, Shape shape, List<List<Integer>> pages, int fault, int readAhead, Growth growth,
                       boolean shared, int again) {

        /**
         * The text of the case's specification.
         *
         * @return the text
         */
        String text() {
            String items = """
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                    """;
            String feed = """
                      feed l%d%s "https://source.test/l%d%s?page=${page}" {
                        start page = 0
                    %s    next page = jq '.next'
                      }
                    """;
            String list = """
                      get l%d "https://source.test/l%d" {
                    %s  }
                    """;
            String functions = switch (shape) {
                case LIST_THEN_FEED -> """
                          get l0 "https://source.test/l0" {
                        %s    call l1()
                          }
                        """.formatted(items) + feed.formatted(1, "", 1, "", items);
                case TWO_LISTS -> """
                          get start "https://source.test/start" {
                            call l0()
                            call l1()
                          }
                        """ + list.formatted(0, 0, items) + list.formatted(1, 1, items);
                case TWO_FEEDS -> """
                          get start "https://source.test/start" {
                            call l0()
                            call l1()
                          }
                        """ + feed.formatted(0, "", 0, "", items) + feed.formatted(1, "", 1, "", items);
                case NEW_ID -> """
                          get start "https://source.test/extracts" {
                            call l0(jobId = jq '.jobId')
                          }
                        """ + feed.formatted(0, "(jobId)", 0, "/${jobId}", items);
                case CARRIED -> """
                          get start "https://source.test/start" {
                            call l0()
                          }
                        """ + feed.formatted(0, "", 0, "", items).replace("    next page = jq '.next'\n",
                        "    next page = jq '.next'\n    carry page = jq '.delta'\n");
            };
            return """
                    specification LISTINGS "made-up listings %d" {
                      uses api 1, jq 1
                      topic "%s"

                    %s}
                    """.formatted(number, TOPIC, functions);
        }

        /**
         * The positions of a listing's page, as the source gives them.
         *
         * @param listing the listing
         * @param page    the page
         * @param grown   whether the source has grown: the last page has gained an entry, as the case's growth says
         * @return the positions
         */
        List<String> positions(int listing, int page, boolean grown) {
            List<Integer> sizes = pages.get(listing);
            int first = sizes.subList(0, page).stream().mapToInt(Integer::intValue).sum();
            String prefix = prefix(listing);
            // shared positions: the second listing gives its numbers from its highest down, so its first entries may
            // be its own while the first listing's last entry comes later in it
            int count = sizes.stream().mapToInt(Integer::intValue).sum();
            boolean down = shared && listing == 1;
            List<String> positions = new ArrayList<>(IntStream.rangeClosed(first + 1, first + sizes.get(page))
                    .map(n -> down ? count + 1 - n : n).mapToObj(n -> prefix + n).toList());
            if (grown && page == sizes.size() - 1) {
                String gained = prefix + "new";
                switch (growth) {
                    case AT_END -> positions.add(gained);
                    case AT_FRONT -> positions.addFirst(gained);
                    case LAST_REPLACED -> positions.set(positions.size() - 1, gained);
                }
            }
            return List.copyOf(positions);
        }

        /**
         * The entry a listing gains once the source has grown.
         *
         * @param listing the listing
         * @return its position
         */
        String gained(int listing) {
            return prefix(listing) + "new";
        }

        // what a listing's positions start with: its own letter, or one all listings share
        private String prefix(int listing) {
            return shared ? "n" : String.valueOf((char) ('a' + listing));
        }

        /**
         * The positions of a listing, in its order.
         *
         * @param listing the listing
         * @param grown   whether the source has grown
         * @return the positions
         */
        List<String> positions(int listing, boolean grown) {
            List<String> positions = new ArrayList<>();
            for (int page = 0; page < pages.get(listing).size(); page++) {
                positions.addAll(positions(listing, page, grown));
            }
            return positions;
        }

        /**
         * The case as text, to run it again.
         *
         * @return the description
         */
        String describe() {
            return "listing case " + number + " (-D" + LISTING_PROPERTY + "=" + number + "): " + shape + ", pages "
                    + pages + ", fault at " + fault + (again < 0 ? "" : " and again at " + again) + ", read-ahead "
                    + readAhead + ", growth " + growth + (shared ? ", positions shared" : "") + "\n" + text();
        }
    }

    /**
     * The source of a case, which a test scripts: each listing's pages, a new job id each time the start asks.
     */
    static final class Source {

        private final ListingCase listingCase;
        private final AtomicInteger jobs = new AtomicInteger();
        private volatile boolean grown;

        Source(ListingCase listingCase) {
            this.listingCase = listingCase;
        }

        // each listing's last page gains an entry, as the case's growth says
        void grow() {
            grown = true;
        }

        Answer answer(Received request) {
            String path = request.path();
            if ("/start".equals(path)) {
                return Answer.json("{}");
            }
            if ("/extracts".equals(path)) {
                return Answer.json("{\"jobId\": \"job-" + jobs.incrementAndGet() + "\"}");
            }
            int listing = path.charAt(2) - '0';
            String page = request.query("page");
            List<Integer> sizes = listingCase.pages().get(listing);
            if (page != null && page.startsWith("d")) {
                // the delta d0 gives the entry the source gained, once it has grown, and the delta d1; d1 gives nothing
                String gained = listingCase.gained(listing);
                return grown && "d0".equals(page)
                        ? Answer.json("{\"items\": [{\"id\": \"" + gained + "\"}], \"delta\": \"d1\"}")
                        : Answer.json("{\"items\": [], \"delta\": \"" + page + "\"}");
            }
            int number = page == null ? 0 : Integer.parseInt(page);
            if (number >= sizes.size()) {
                return Answer.json("{\"items\": []}");
            }
            String items = listingCase.positions(listing, number, grown).stream()
                    .map(position -> "{\"id\": \"" + position + "\"}").collect(Collectors.joining(", "));
            String next = number < sizes.size() - 1 ? ", \"next\": " + (number + 1) : ", \"delta\": \"d0\"";
            return Answer.json("{\"items\": [" + items + "]" + next + "}");
        }
    }

    private ListingGenerator() {
    }

    /**
     * The numbers of the cases of this run: the one case of {@code -Dengine.listing}, none when another property
     * runs one made-up case or crawl alone, or the cases from 0 to {@code -Dengine.listings} ({@link #LISTINGS} by
     * default).
     *
     * @return the numbers
     */
    static List<Integer> numbers() {
        Integer only = Integer.getInteger(LISTING_PROPERTY);
        if (only != null) {
            return List.of(only);
        }
        if (Integer.getInteger(CaseGenerator.CASE_PROPERTY) != null
                || Integer.getInteger(CaseGenerator.CRAWL_PROPERTY) != null) {
            return List.of();
        }
        return IntStream.range(0, Integer.getInteger(LISTINGS_PROPERTY, LISTINGS)).boxed().toList();
    }

    /**
     * Makes a case.
     *
     * @param seed   the seed
     * @param number the case's number
     * @return the case
     */
    static ListingCase generate(long seed, int number) {
        SplittableRandom random = new SplittableRandom((seed * 0x9E3779B97F4A7C15L + number) ^ 0x3C6EF372FE94F82BL);
        Shape shape = Shape.values()[number % Shape.values().length];
        int listings = shape == Shape.NEW_ID || shape == Shape.CARRIED ? 1 : 2;
        List<List<Integer>> pages = new ArrayList<>();
        for (int listing = 0; listing < listings; listing++) {
            boolean feed = switch (shape) {
                case LIST_THEN_FEED -> listing == 1;
                case TWO_LISTS -> false;
                case TWO_FEEDS, NEW_ID, CARRIED -> true;
            };
            int count = feed ? random.nextInt(1, 5) : 1;
            List<Integer> sizes = new ArrayList<>();
            for (int page = 0; page < count; page++) {
                sizes.add(random.nextInt(1, 5));
            }
            pages.add(List.copyOf(sizes));
        }
        int total = pages.stream().flatMap(List::stream).mapToInt(Integer::intValue).sum();
        int fault = random.nextInt(8) == 0 ? -1 : random.nextInt(total);
        int readAhead = random.nextInt(4);
        Growth growth = Growth.values()[random.nextInt(Growth.values().length)];
        boolean shared = listings > 1 && random.nextInt(3) == 0;
        ListingCase made = new ListingCase(number, shape, List.copyOf(pages), fault, readAhead, growth, shared, -1);
        if (fault < 0) {
            return made;
        }
        // a store refuses a position at its first publish: with shared positions, that may be in a listing before
        List<String> whole = ListingOracle.whole(made, false);
        int first = whole.indexOf(whole.get(fault));
        // the end of the page the fault is in, and of its listing: the second fault is after it in one of them
        int pageEnd = 0;
        int listingEnd = 0;
        for (List<Integer> sizes : pages) {
            listingEnd += sizes.stream().mapToInt(Integer::intValue).sum();
            if (listingEnd > first) {
                for (int size : sizes) {
                    pageEnd += size;
                    if (pageEnd > first) {
                        break;
                    }
                }
                break;
            }
            pageEnd = listingEnd;
        }
        int end = first + 1 < pageEnd && random.nextBoolean() ? pageEnd : listingEnd;
        int again = random.nextInt(3) == 0 && first + 1 < end ? random.nextInt(first + 1, end) : -1;
        return new ListingCase(number, shape, List.copyOf(pages), first, readAhead, growth, shared, again);
    }
}
