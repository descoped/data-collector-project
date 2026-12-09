package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.Crawl;
import io.descoped.dc.api.model.Fetch;
import io.descoped.dc.api.model.FollowLinks;
import io.descoped.dc.api.model.RobotsSitemaps;
import io.descoped.dc.api.model.SitemapSource;
import io.descoped.dc.api.model.SitemapUrl;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.Within;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.dsl.syntax.CrawlLine;
import io.descoped.dc.dsl.syntax.FetchWith;
import io.descoped.dc.dsl.syntax.IntegerLiteral;
import io.descoped.dc.dsl.syntax.Keep;
import io.descoped.dc.dsl.syntax.Name;
import io.descoped.dc.dsl.syntax.Pages;
import io.descoped.dc.dsl.syntax.RequestAuth;
import io.descoped.dc.dsl.syntax.Revisit;
import io.descoped.dc.dsl.syntax.RobotsAllow;
import io.descoped.dc.dsl.syntax.Sitemaps;
import io.descoped.dc.dsl.syntax.Span;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * A crawl: its URL, its login, the fetcher of its HTML pages, its scope, its sitemaps, the kinds it keeps, its bound
 * and its overrides of robots.txt. Its places, under the crawl's {@code StepAddress.of(id)}: {@code .part("url")}; the
 * <code>auth</code> line's name {@code .part("login")}; the <code>fetch with</code> line {@code .part("fetch")}, with
 * its options under it as a request's are; each <code>within</code> line {@code .part("within").index(i)}, its prefix
 * {@code .part("prefix")} and each except {@code .part("except").index(j)} under it; the <code>sitemaps</code> line
 * {@code .part("sitemaps")} and each of its sources {@code .part("sitemaps").index(k)}; the <code>follow</code> line
 * {@code .part("follow")}, its depth {@code .part("depth")} and its query {@code .part("region")} under it; the
 * <code>keep</code> line
 * {@code .part("keep")} and each kind {@code .part("keep").index(k)}; the number of <code>pages at most</code>
 * {@code .part("pages")}; the number of <code>revisit after</code> {@code .part("revisit")}; and the prefix of each <code>robots allow</code> {@code .part("robotsAllow").index(i)}. A
 * kind written twice is reported ({@link ModelCodes#DUPLICATE_KIND}), as is robots or a sitemap's URL written whole
 * twice in <code>sitemaps from</code> ({@link ModelCodes#DUPLICATE_SITEMAP}), and so is a most, a depth or days
 * below 1
 * ({@link ModelCodes#OUT_OF_RANGE}).
 */
final class CrawlReader {

    private static final String WITHIN = "within";
    private static final String SITEMAPS = "sitemaps";
    private static final String KEEP = "keep";

    private CrawlReader() {
    }

    /**
     * The crawl, whose own place and name the function reader has put at its address.
     */
    static Crawl crawl(Reading reading, io.descoped.dc.dsl.syntax.Crawl crawl, StepAddress at) {
        reading.put(at.part("url"), crawl.url().span());
        Value url = ValueReader.value(reading, crawl.url());
        CrawlLines lines = new CrawlLines(reading, at);
        crawl.lines().forEach(lines::read);
        return new Crawl(crawl.name().text(), url, lines.login, lines.fetch, lines.within, lines.sitemaps,
                lines.followLinks(), lines.keep, lines.pages, lines.revisit, lines.robotsAllow);
    }

    // what the lines of a crawl say, as they are read
    private static final class CrawlLines {

        private final Reading reading;
        private final StepAddress at;
        private final List<Within> within = new ArrayList<>();
        private final List<SitemapSource> sitemaps = new ArrayList<>();
        private final List<String> keep = new ArrayList<>();
        private final List<Value> robotsAllow = new ArrayList<>();
        private final Map<String, Span> seen = new HashMap<>();
        private String login;
        private Fetch fetch;
        private FollowLinks follow;
        private boolean follows;
        private Long pages;
        private Long revisit;

        CrawlLines(Reading reading, StepAddress at) {
            this.reading = reading;
            this.at = at;
        }

        void read(CrawlLine line) {
            switch (line) {
                case RequestAuth auth -> {
                    if (reading.once(seen, "auth", auth.span())) {
                        reading.put(at.part("login"), auth.name().span());
                        login = auth.name().text();
                    }
                }
                case FetchWith written -> {
                    if (reading.once(seen, "fetch", written.span())) {
                        fetch = FetchReader.read(reading, written, at.part("fetch"));
                    }
                }
                case io.descoped.dc.dsl.syntax.Within written -> within.add(within(reading, written,
                        at.part(WITHIN).index(within.size())));
                case Sitemaps written -> {
                    if (reading.once(seen, SITEMAPS, written.span())) {
                        sitemaps(reading, written, at.part(SITEMAPS), sitemaps);
                    }
                }
                case io.descoped.dc.dsl.syntax.FollowLinks written -> {
                    if (reading.once(seen, "follow", written.span())) {
                        follows = true;
                        follow = follow(reading, written, at.part("follow"));
                    }
                }
                case Keep written -> {
                    if (reading.once(seen, KEEP, written.span())) {
                        keep(reading, written, at.part(KEEP), keep);
                    }
                }
                case Pages written -> {
                    if (reading.once(seen, "pages", written.span())) {
                        pages = pages(reading, written, at.part("pages"));
                    }
                }
                case Revisit written -> {
                    if (reading.once(seen, "revisit", written.span())) {
                        revisit = revisit(reading, written, at.part("revisit"));
                    }
                }
                case RobotsAllow written -> {
                    reading.put(at.part("robotsAllow").index(robotsAllow.size()), written.prefix().span());
                    robotsAllow.add(ValueReader.value(reading, written.prefix()));
                }
            }
        }

        // the parser refuses a crawl without a within or a source of URLs; a follow whose depth is reported is read
        // as a depth of 1, so that the crawl still has a source of URLs
        FollowLinks followLinks() {
            return follow == null && follows ? new FollowLinks(1, null) : follow;
        }
    }

    private static Within within(Reading reading, io.descoped.dc.dsl.syntax.Within within, StepAddress at) {
        reading.put(at, within.span());
        reading.put(at.part("prefix"), within.prefix().span());
        Value prefix = ValueReader.value(reading, within.prefix());
        List<Value> except = new ArrayList<>(within.except().size());
        for (io.descoped.dc.dsl.syntax.Value value : within.except()) {
            reading.put(at.part("except").index(except.size()), value.span());
            except.add(ValueReader.value(reading, value));
        }
        return new Within(prefix, except);
    }

    // each source once: robots, or a URL written whole; a second one is reported and left out
    private static void sitemaps(Reading reading, Sitemaps written, StepAddress at, List<SitemapSource> sitemaps) {
        reading.put(at, written.span());
        Map<String, Span> seen = new HashMap<>();
        for (io.descoped.dc.dsl.syntax.SitemapSource source : written.sources()) {
            SitemapSource read = switch (source) {
                case io.descoped.dc.dsl.syntax.RobotsSitemaps _ -> new RobotsSitemaps();
                case io.descoped.dc.dsl.syntax.SitemapUrl sitemap -> new SitemapUrl(ValueReader.value(reading,
                        sitemap.url()));
            };
            String key = switch (read) {
                case RobotsSitemaps _ -> "robots";
                case SitemapUrl(var url) -> url instanceof Template template && !template.hasPlaceholders()
                        ? "url " + template.text() : null;
            };
            Span first = key == null ? null : seen.putIfAbsent(key, source.span());
            if (first != null) {
                reading.report(ModelCodes.DUPLICATE_SITEMAP, source.span(), (read instanceof RobotsSitemaps
                        ? "robots" : "the sitemap") + " is written twice in sitemaps from; the first is at "
                        + Reading.at(first));
                continue;
            }
            reading.put(at.index(sitemaps.size()), source.span());
            sitemaps.add(read);
        }
    }

    // the links a crawl follows: a depth below 1 is reported, and the line is read as none
    private static FollowLinks follow(Reading reading, io.descoped.dc.dsl.syntax.FollowLinks written, StepAddress at) {
        reading.put(at, written.span());
        IntegerLiteral depth = written.depth();
        reading.put(at.part("depth"), depth.span());
        io.descoped.dc.api.model.Query region = written.region() == null ? null
                : QueryReader.query(reading, written.region(), at.part("region"));
        if (depth.value() < 1 || depth.value() > Integer.MAX_VALUE) {
            reading.report(ModelCodes.OUT_OF_RANGE, depth.span(), "the depth of the links a crawl follows, "
                    + Reading.shown(depth.written()) + ", is " + (depth.value() < 1 ? "below 1" : "too large"));
            return null;
        }
        return new FollowLinks((int) depth.value(), region);
    }

    // each kind once: a second one is reported and left out
    private static void keep(Reading reading, Keep written, StepAddress at, List<String> keep) {
        reading.put(at, written.span());
        Map<String, Span> kinds = new HashMap<>();
        for (Name kind : written.kinds()) {
            if (reading.unique(kinds, kind, ModelCodes.DUPLICATE_KIND, "the kind")) {
                reading.put(at.index(keep.size()), kind.span());
                keep.add(kind.text());
            }
        }
    }

    // the days of the revisit, from 1; a smaller number is reported and read as none
    private static Long revisit(Reading reading, Revisit written, StepAddress at) {
        reading.put(at, written.days().span());
        long days = written.days().value();
        if (days < 1) {
            reading.report(ModelCodes.OUT_OF_RANGE, written.days().span(), "the days of a revisit after, "
                    + Reading.shown(written.days().written()) + ", is below 1");
            return null;
        }
        return days;
    }

    // the most entries, from 1; a smaller one is reported and read as none
    private static Long pages(Reading reading, Pages written, StepAddress at) {
        reading.put(at, written.most().span());
        long most = written.most().value();
        if (most < 1) {
            reading.report(ModelCodes.OUT_OF_RANGE, written.most().span(), "the most entries of a crawl, "
                    + Reading.shown(written.most().written()) + ", is below 1");
            return null;
        }
        return most;
    }
}
