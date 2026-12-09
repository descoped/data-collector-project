package io.descoped.dc.core.crawl;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * The sitemaps of a crawl, read into its frontier in the order the text names them: {@code robots} stands for the
 * {@code Sitemap:} lines of the {@code robots.txt} of each origin of the scope, in scope order and file order, and a
 * URL for that sitemap. An index's sitemaps are read depth first, in its order.
 * <p>
 * A sitemap is read once a run, at most {@value #MOST_SITEMAPS} a run, and only of an origin of the scope; one the text
 * names (or an index lists) only where {@code robots.txt} allows it or the override takes it, while one a
 * {@code robots.txt} lists is allowed by that listing. A sitemap the text or a {@code robots.txt} names is at depth 0,
 * one an index lists one deeper; an index at depth {@value #DEEPEST_INDEX} is read, and the sitemaps it lists are not.
 * <p>
 * An entry is taken only when its host is the host of its sitemap, as listed (sitemaps.org: one host a sitemap), it is
 * in the scope, and {@code robots.txt} allows it or the override takes it; its {@code lastmod} is kept. Reading ends
 * when the frontier is full.
 * <p>
 * Each sitemap the seeding comes to is reported ({@link SitemapReport}): read, incomplete (over a limit of the
 * standard, or not a sitemap that can be read: the entries before count), cut by the full frontier, gone (404, 410),
 * refused (another status a sitemap is not), a redirect not followed, too large, out of the scope, disallowed, too deep
 * or too many. What fetches a sitemap fails the run on a 5xx, a 429 or no answer: the seeding does not catch it.
 */
public final class SitemapSeed {

    /**
     * The most sitemaps a run reads.
     */
    public static final int MOST_SITEMAPS = 1000;

    /**
     * The depth of the deepest index whose sitemaps are read: 2 reads three levels of sitemaps.
     */
    public static final int DEEPEST_INDEX = 2;

    private static final String TOO_LARGE = "response.too-large";

    /**
     * Where a crawl's sitemaps come from, in the order the text names them.
     *
     * @param robots whether it is the {@code Sitemap:} lines of the scope's {@code robots.txt} files
     * @param url    the canonical URL of a sitemap, or {@code null} for {@code robots}
     */
    public record Source(boolean robots, String url) {

        /**
         * The {@code Sitemap:} lines of the scope's {@code robots.txt} files.
         */
        public static final Source ROBOTS = new Source(true, null);

        /**
         * A sitemap the text names.
         *
         * @param url its canonical URL
         * @return the source
         */
        public static Source of(String url) {
            return new Source(false, Objects.requireNonNull(url, "url"));
        }

        /**
         * The source as the fingerprint of a crawl counts it.
         *
         * @return {@code robots}, or the URL
         */
        public String text() {
            return robots ? "robots" : url;
        }
    }

    /**
     * What fetches a sitemap.
     */
    @FunctionalInterface
    public interface Fetcher {
        /**
         * Fetches a sitemap.
         *
         * @param url its canonical URL
         * @return its answer
         * @throws RuntimeException the run's failure: no answer, a 5xx or a 429 after the request's attempts
         */
        Answer fetch(String url);
    }

    /**
     * The answer to a sitemap's request: its status and its body, or the code of what refused it before an answer
     * came.
     *
     * @param status the status, or -1 when a code refused it
     * @param code   the code of a redirect that was not followed, or {@code response.too-large}; or {@code null}
     * @param body   the body, or {@code null}; closed with the answer
     */
    public record Answer(int status, String code, InputStream body) implements Closeable {

        /**
         * Closes the body.
         *
         * @throws IOException when it cannot be closed
         */
        @Override
        public void close() throws IOException {
            if (body != null) {
                body.close();
            }
        }
    }

    /**
     * Where the seeding puts what it finds.
     */
    public interface Sink {
        /**
         * Offers an entry to the frontier.
         *
         * @param entry the entry
         * @return what became of it
         */
        Frontier.Fate append(CrawlEntry entry);

        /**
         * Whether the frontier is full: the seeding ends.
         *
         * @return {@code true} when it is
         */
        boolean full();

        /**
         * Tells what became of a sitemap.
         *
         * @param report the report
         */
        void reported(SitemapReport report);
    }

    // ends a reading the full frontier cut; it never leaves this class
    private static final class Full extends RuntimeException {
        private static final long serialVersionUID = 1L;

        Full() {
            super(null, null, false, false);
        }
    }

    private final Scope scope;
    private final RobotsRules robots;
    private final Fetcher fetcher;
    private final Sink sink;
    private final Set<String> read = new HashSet<>();
    private int count;

    /**
     * A seeding.
     *
     * @param scope   the crawl's scope
     * @param robots  the crawl's robots rules, with the file of every origin of the scope
     * @param fetcher what fetches a sitemap
     * @param sink    where the entries and the reports go
     */
    public SitemapSeed(Scope scope, RobotsRules robots, Fetcher fetcher, Sink sink) {
        this.scope = scope;
        this.robots = robots;
        this.fetcher = fetcher;
        this.sink = sink;
    }

    /**
     * Reads the sitemaps of the sources, in order, until they end or the frontier is full.
     *
     * @param sources where the sitemaps come from, in the order written
     */
    public void seed(List<Source> sources) {
        for (Source source : sources) {
            boolean open = source.robots() ? readListed() : read(source.url(), 0, false);
            if (!open) {
                return;
            }
        }
    }

    // the sitemaps the robots.txt of each origin of the scope lists; false when the frontier is full
    private boolean readListed() {
        for (String origin : scope.origins()) {
            RobotsTxt file = robots.file(origin);
            for (URI listed : file == null ? List.<URI>of() : file.sitemaps()) {
                if (!read(listed.toString(), 0, true)) {
                    return false;
                }
            }
        }
        return true;
    }

    // one sitemap, and an index's sitemaps after it; false when the frontier is full
    private boolean read(String written, int depth, boolean listed) {
        if (sink.full()) {
            return false;
        }
        String url = CanonicalUrl.of(written);
        if (url == null || !read.add(url)) {
            return true;
        }
        if (!scope.origins().contains(CanonicalUrl.origin(url))) {
            sink.reported(new SitemapReport(url, depth, SitemapReport.Outcome.OUT_OF_SCOPE, null, null, null));
            return true;
        }
        if (!listed && robots.check(url) == RobotsRules.Verdict.DISALLOWED) {
            sink.reported(new SitemapReport(url, depth, SitemapReport.Outcome.DISALLOWED, null, null, null));
            return true;
        }
        if (count >= MOST_SITEMAPS) {
            sink.reported(new SitemapReport(url, depth, SitemapReport.Outcome.TOO_MANY, null, null, null));
            return true;
        }
        count++;
        List<String> listedSitemaps = new ArrayList<>();
        Reading reading = new Reading(url, listedSitemaps);
        try (Answer answer = fetcher.fetch(url)) {
            reading.read(answer);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        sink.reported(new SitemapReport(url, depth, reading.outcome, reading.status, reading.entries, reading.code));
        return reading.outcome != SitemapReport.Outcome.CUT && readIndexed(listedSitemaps, depth);
    }

    // the sitemaps an index at a depth lists; false when the frontier is full
    private boolean readIndexed(List<String> listedSitemaps, int depth) {
        for (String sitemap : listedSitemaps) {
            if (depth >= DEEPEST_INDEX) {
                String canonical = CanonicalUrl.of(sitemap);
                if (canonical != null) {
                    sink.reported(new SitemapReport(canonical, depth + 1, SitemapReport.Outcome.TOO_DEEP, null, null,
                            null));
                }
            } else if (!read(sitemap, depth + 1, false)) {
                return false;
            }
        }
        return true;
    }

    // the reading of one sitemap's answer
    private final class Reading {
        private final String host;
        private final List<String> sitemaps;
        private SitemapReport.Outcome outcome;
        private Integer status;
        private Integer entries;
        private String code;
        private int given;

        Reading(String url, List<String> sitemaps) {
            this.host = URI.create(url).getHost();
            this.sitemaps = sitemaps;
        }

        void read(Answer answer) throws IOException {
            if (answer.code() != null) {
                code = answer.code();
                outcome = TOO_LARGE.equals(code) ? SitemapReport.Outcome.TOO_LARGE : SitemapReport.Outcome.REDIRECT;
                return;
            }
            status = answer.status();
            if (status == 404 || status == 410) {
                outcome = SitemapReport.Outcome.GONE;
                return;
            }
            if (status < 200 || status >= 300) {
                outcome = SitemapReport.Outcome.REFUSED;
                return;
            }
            try {
                entries = SitemapReader.read(answer.body(), page -> {
                    given++;
                    page(page);
                }, sitemap -> {
                    given++;
                    sitemaps.add(sitemap.loc().toString());
                }).entries();
                outcome = SitemapReport.Outcome.READ;
            } catch (SitemapException _) {
                outcome = SitemapReport.Outcome.INCOMPLETE;
                entries = given;
            } catch (Full _) {
                outcome = SitemapReport.Outcome.CUT;
                entries = given;
            }
        }

        // a page of a sitemap: taken when its host is the sitemap's, it is in the scope and robots allows it
        private void page(SitemapEntry page) {
            String url = CanonicalUrl.of(page.loc().toString());
            if (url == null || !host.equals(URI.create(url).getHost()) || !scope.contains(url)) {
                return;
            }
            RobotsRules.Verdict verdict = robots.check(url);
            if (verdict == RobotsRules.Verdict.DISALLOWED) {
                return;
            }
            sink.append(new CrawlEntry(url, CrawlEntry.Found.SITEMAP, 0,
                    page.lastmod() == null ? null : page.lastmod().text(), verdict == RobotsRules.Verdict.OVERRIDDEN));
            if (sink.full()) {
                throw new Full();
            }
        }
    }
}
