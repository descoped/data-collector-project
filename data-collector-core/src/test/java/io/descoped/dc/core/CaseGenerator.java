package io.descoped.dc.core;

import io.descoped.dc.core.CaseFault.Kind;
import io.descoped.dc.core.CaseShape.Accept;
import io.descoped.dc.core.CaseShape.Body;
import io.descoped.dc.core.CaseShape.Format;
import io.descoped.dc.core.CaseShape.Item;
import io.descoped.dc.core.CaseShape.Key;
import io.descoped.dc.core.CaseShape.Method;
import io.descoped.dc.core.CaseShape.Paging;
import io.descoped.dc.core.CaseShape.Requests;
import io.descoped.dc.core.CaseShape.Retry;
import io.descoped.dc.core.CaseShape.Split;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.stream.IntStream;

/**
 * Makes made-up cases from a seed: the same seed and number give the same case on every machine. The randomness is a
 * {@link SplittableRandom} of the seed and the case's number alone, so one case can be made again without the others.
 * <p>
 * What the generator leaves out (the ids are those of the engine inventory; the pin tests hold each of them):
 * <ul>
 * <li>An item that stores nothing (X3). Every item stores itself, or calls its document, which stores.</li>
 * <li>A page function without items, or with a {@code call} after them (X11); a step after a {@code call} (X12,
 * H3a): {@link CaseText} puts every call last.</li>
 * <li>An {@code each} split with XPath (X26): an {@code each} is in JSON cases only.</li>
 * <li>An item stream ({@code json-items}, {@code xml-items}) in a feed: its body is read by its items alone, so no
 * {@code next} can be read from it, and a feed of it has one page; one {@code get} covers it. It is never
 * in a request that is not a {@code get} (X31).</li>
 * <li>A {@code process} step: it is left to the text tests that have a processor of their own
 * ({@code EngineNodeKindPinsTest}).</li>
 * <li>Signed bodies and certificates.</li>
 * </ul>
 * A read of a variable that is not set, a start of one among them, and a feed whose URL does not read its paging
 * value, the check of the variables refuses (the tests of {@code ModelVariables}). The read-ahead, a task setting,
 * is 0 to 5.
 */
final class CaseGenerator {

    /**
     * The most pages of a feed.
     */
    static final int MOST_PAGES = 8;

    /**
     * The most entries of a page.
     */
    static final int MOST_ENTRIES = 12;

    /**
     * The share, in percent, of the cases with a fault whose fault is a stop at a publish.
     */
    static final int PUBLISH_STOPS = 15;

    /**
     * The share, in percent, of the cases whose host is busy: one request answered 429.
     */
    static final int BUSY_HOSTS = 25;

    /**
     * The share, in percent, of the cases whose host is slow: every document answered late.
     */
    static final int SLOW_HOSTS = 15;

    /**
     * The seed of the default run of cases.
     */
    static final long SEED = 1;

    /**
     * The number of cases of the default run.
     */
    static final int CASES = 400;

    /**
     * The number of made-up crawls of the default run.
     */
    static final int CRAWLS = 200;

    /**
     * The share, in percent, of the made-up crawls with a fault.
     */
    static final int CRAWL_FAULTS = 50;

    // the system properties that run other cases: another seed, more cases, or one case alone; more crawls, or one
    // crawl alone
    static final String SEED_PROPERTY = "comparison.seed";
    static final String CASES_PROPERTY = "comparison.cases";
    static final String CASE_PROPERTY = "comparison.case";
    static final String CRAWLS_PROPERTY = "comparison.crawls";
    static final String CRAWL_PROPERTY = "comparison.crawl";

    private final SplittableRandom random;
    private final SplittableRandom limits;
    private final SplittableRandom publishStops;
    private final SplittableRandom busyHosts;

    /**
     * The seed of this run of cases: {@code -Dcomparison.seed}, or {@link #SEED}.
     *
     * @return the seed
     */
    static long seed() {
        return Long.getLong(SEED_PROPERTY, SEED);
    }

    /**
     * The numbers of the cases of this run: the one case of {@code -Dcomparison.case}, none when
     * {@code -Dcomparison.crawl} runs one crawl alone, or the cases from 0 to {@code -Dcomparison.cases} ({@link #CASES}
     * by default).
     *
     * @return the numbers
     */
    static List<Integer> numbers() {
        Integer only = Integer.getInteger(CASE_PROPERTY);
        if (only != null) {
            return List.of(only);
        }
        if (Integer.getInteger(CRAWL_PROPERTY) != null) {
            return List.of();
        }
        return IntStream.range(0, Integer.getInteger(CASES_PROPERTY, CASES)).boxed().toList();
    }

    /**
     * Whether this run covers at least the cases of the default run, so the count of what it covered holds.
     *
     * @return whether it does
     */
    static boolean coversTheDefault() {
        return Integer.getInteger(CASE_PROPERTY) == null && Integer.getInteger(CRAWL_PROPERTY) == null
                && Integer.getInteger(CASES_PROPERTY, CASES) >= CASES;
    }

    /**
     * The numbers of the made-up crawls of this run: the one crawl of {@code -Dcomparison.crawl}, none when
     * {@code -Dcomparison.case} runs one case alone, or the crawls from 0 to {@code -Dcomparison.crawls}
     * ({@link #CRAWLS} by default).
     *
     * @return the numbers
     */
    static List<Integer> crawlNumbers() {
        Integer only = Integer.getInteger(CRAWL_PROPERTY);
        if (only != null) {
            return List.of(only);
        }
        if (Integer.getInteger(CASE_PROPERTY) != null) {
            return List.of();
        }
        return IntStream.range(0, Integer.getInteger(CRAWLS_PROPERTY, CRAWLS)).boxed().toList();
    }

    /**
     * Whether this run covers at least the crawls of the default run, so the count of what they covered holds.
     *
     * @return whether it does
     */
    static boolean coversTheDefaultCrawls() {
        return Integer.getInteger(CASE_PROPERTY) == null && Integer.getInteger(CRAWL_PROPERTY) == null
                && Integer.getInteger(CRAWLS_PROPERTY, CRAWLS) >= CRAWLS;
    }

    /**
     * The made-up crawl of a seed and a number: a site and the crawl of it ({@link CrawlGenerator}), and, in
     * {@value #CRAWL_FAULTS} percent of them, a fault of the first run, placed by what the reference says a run
     * without it gives ({@link CrawlOracle#plain}). Its randomness is its own, so the cases of feeds are as they were.
     *
     * @param seed   the seed
     * @param number the number of the crawl
     * @return the crawl
     */
    static GeneratedCrawl crawl(long seed, int number) {
        SplittableRandom random = new SplittableRandom((seed * 0x9E3779B97F4A7C15L + number) ^ 0x5851F42D4C957F2DL);
        CrawlShape shape = CrawlGenerator.shape(random);
        CrawlFault fault = random.nextInt(100) < CRAWL_FAULTS ? CrawlGenerator.fault(shape, random) : CrawlFault.NONE;
        return new GeneratedCrawl(seed, number, shape, fault);
    }

    private CaseGenerator(long seed, int number) {
        this.random = new SplittableRandom(seed * 0x9E3779B97F4A7C15L + number);
        this.limits = new SplittableRandom((seed * 0x9E3779B97F4A7C15L + number) ^ 0xC2B2AE3D27D4EB4FL);
        this.publishStops = new SplittableRandom((seed * 0x9E3779B97F4A7C15L + number) ^ 0x165667B19E3779F9L);
        this.busyHosts = new SplittableRandom((seed * 0x9E3779B97F4A7C15L + number) ^ 0x27D4EB2F165667C5L);
    }

    /**
     * The case of a seed and a number.
     *
     * @param seed   the seed
     * @param number the number of the case
     * @return the case
     */
    static GeneratedCase generate(long seed, int number) {
        CaseGenerator generator = new CaseGenerator(seed, number);
        CaseShape shape = generator.shape();
        CaseFault fault = CaseFault.NONE;
        if (generator.random.nextBoolean()) {
            Kind kind = Kind.values()[1 + generator.random.nextInt(Kind.STOP_AT_PUBLISH.ordinal() - 1)];
            // a stop at a publish comes from a random of its own, so the cases it does not take are as they were
            // before it
            if (generator.publishStops.nextInt(100) < PUBLISH_STOPS) {
                kind = Kind.STOP_AT_PUBLISH;
            }
            shape = CaseFaults.prepare(shape, kind, generator.random);
            fault = CaseFaults.place(shape, kind, generator.random);
        }
        if (!CaseFaults.valid(shape, fault)) {
            throw new IllegalStateException("the generator made a case it does not allow: " + shape + " " + fault);
        }
        return new GeneratedCase(seed, number, shape, fault);
    }

    private CaseShape shape() {
        Format format = chance(60) ? Format.JSON : Format.XML;
        Paging paging = chance(70) ? paging() : null;
        Split split = paging == null && chance(35) ? Split.STREAM : Split.QUERY;
        Key key = chance(50) ? Key.QUERY : chance(50) ? Key.REGEX : Key.SUM;
        List<Integer> pages = pages(paging);
        int bare = -1;
        if (paging != null && !paging.byPosition() && format == Format.JSON && split == Split.QUERY && chance(20)) {
            bare = random.nextInt(pages.size());
            pages.set(bare, 0);
        }
        Item item = item(format);
        Requests requests = requests(item);
        boolean limit = chance(15);
        int[] threads = {1, 2, 4, 0};
        return new CaseShape(format, split, key, paging, pages, bare, item, requests, limit,
                threads[random.nextInt(threads.length)]);
    }

    // a feed resumes at the page after its last complete page, by the number of the page or by position
    private Paging paging() {
        return new Paging(random.nextInt(6), random.nextBoolean(), random.nextBoolean());
    }

    // the entries of each page: few pages and few entries are more likely than many
    private List<Integer> pages(Paging paging) {
        List<Integer> pages = new ArrayList<>();
        int count = paging == null ? 1 : 1 + random.nextInt(1 + random.nextInt(MOST_PAGES));
        for (int page = 0; page < count; page++) {
            int entries = random.nextInt(1 + random.nextInt(MOST_ENTRIES + 1));
            // a feed by position reads no page that holds no entry: only the page after the last is empty
            if (paging != null && paging.byPosition() && entries == 0) {
                entries = 1 + random.nextInt(4);
            }
            pages.add(entries);
        }
        return pages;
    }

    private Item item(Format format) {
        int[] depths = {0, 0, 1, 1, 1, 2, 3};
        int depth = depths[random.nextInt(depths.length)];
        boolean json = format == Format.JSON;
        boolean store = depth == 0 || chance(60);
        Method method = depth == 0 ? Method.GET : Method.values()[random.nextInt(Method.values().length)];
        Body body = method == Method.POST || method == Method.PUT ? Body.values()[random.nextInt(Body.values().length)] : Body.NONE;
        return new Item(store, store && chance(30), chance(30), json && chance(25), depth, method, body,
                json && depth > 0 && chance(25));
    }

    private Requests requests(Item item) {
        Retry retry = chance(40) ? (item.depth() > 0 && item.method() == Method.GET && random.nextBoolean() ? Retry.DOCUMENT : Retry.PAGE) : Retry.NONE;
        Accept accept = item.depth() > 0 && chance(50) ? (random.nextBoolean() ? Accept.CODES : Accept.WHEN) : Accept.NONE;
        // the limits of the source come from a random of their own, so the rest of each case is as it was before
        // sources had limits
        int atOnce = limits.nextInt(100) < 25 ? 1 + limits.nextInt(3) : 0;
        int perSecond = limits.nextInt(100) < 10 ? 200 : 0;
        // a busy host and a slow one come from a random of their own too, so the cases without them are as they were
        int busy = busyHosts.nextInt(100) < BUSY_HOSTS ? 1 + busyHosts.nextInt(8) : 0;
        int slow = busyHosts.nextInt(100) < SLOW_HOSTS ? 5 + busyHosts.nextInt(30) : 0;
        return new Requests(chance(40), chance(40), random.nextBoolean(), retry, accept, atOnce, perSecond, busy, slow);
    }

    private boolean chance(int percent) {
        return random.nextInt(100) < percent;
    }
}
