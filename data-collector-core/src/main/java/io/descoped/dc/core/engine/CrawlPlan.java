package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Crawl;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.SitemapSource;
import io.descoped.dc.api.model.SitemapUrl;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.Within;
import io.descoped.dc.core.crawl.CanonicalUrl;
import io.descoped.dc.core.crawl.Fingerprint;
import io.descoped.dc.core.crawl.RobotsRules;
import io.descoped.dc.core.crawl.Scope;
import io.descoped.dc.core.crawl.SitemapSeed;
import io.descoped.dc.core.value.Values;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A crawl as a run fills it in: its values filled from the specification's parameters, each a canonical URL, its most
 * entries N, and its fingerprint. A value that starts with {@code /} is the source's URL followed by it. The values a
 * parameter fills are checked as the compile checks those the text writes whole, with the same words, and a run with
 * one that fails fails before it sends anything; so does a {@code pages at most} above the operator's most
 * ({@code data.collector.crawl.max-pages}), and a {@code robots allow} on a host the operator does not list
 * ({@code data.collector.crawl.robots-override-hosts}). A message names the crawl, the line and a host, never a path
 * or a query.
 *
 * @param crawl       the crawl
 * @param url         its URL, canonical
 * @param scope       its scope, canonical
 * @param sitemaps    where its sitemaps come from, in order
 * @param most        its most entries, N
 * @param robotsAllow the prefixes of its override, canonical
 * @param fingerprint its fingerprint
 * @param settings    the operator's settings of a crawl
 * @param previous    the topic of the earlier crawl the run compares with, or {@code null}
 * @param base        its fingerprint without the earlier topic and the days of its revisit: what an earlier crawl of
 *                    the same values had
 */
record CrawlPlan(Crawl crawl, String url, Scope scope, List<SitemapSeed.Source> sitemaps, long most,
                 List<String> robotsAllow, String fingerprint, CrawlSettings settings, String previous, String base) {

    /**
     * Fills in and checks a crawl.
     *
     * @param crawl      the crawl
     * @param source     the source's URL, filled in, or {@code null} when the specification has none
     * @param values     what fills the values
     * @param parameters the specification's parameters
     * @param settings   the operator's settings of a crawl
     * @param previous   the topic of the earlier crawl the run compares with, or {@code null}
     * @return the plan
     * @throws ExecutionException when a value, filled in, is not what the crawl may have, its most entries are above
     *                            the operator's, or its override is on a host the operator does not list
     */
    static CrawlPlan of(Crawl crawl, String source, Values values, Map<String, Object> parameters,
                        CrawlSettings settings, String previous) {
        Filler fill = new Filler(crawl.id(), source, values, parameters);
        String of = " of the crawl " + crawl.id();
        Scope scope = scope(crawl, fill, of);
        String url = CanonicalUrl.of(fill.url(crawl.url(), "url"));
        if (url == null || !scope.contains(url)) {
            throw new ExecutionException("crawl.out-of-scope: The URL" + of + " is " + (url == null
                    ? "no http or https URL a crawl can fetch" : "not in its scope"));
        }
        List<SitemapSeed.Source> sitemaps = sitemaps(crawl, fill, scope, of);
        List<String> robotsAllow = robotsAllow(crawl, fill, scope, settings, of);
        long most = crawl.pages() == null ? settings.maxPages() : crawl.pages();
        if (most > settings.maxPages()) {
            throw new ExecutionException("The pages at most " + most + of + " is above the most the operator sets, "
                    + settings.maxPages() + " (" + CrawlSettings.MAX_PAGES + ")");
        }
        String region = crawl.follow() != null && crawl.follow().region() instanceof LanguageQuery(var language,
                var text, _, _) ? language + ":" + text : null;
        List<String> sources = sitemaps.stream().map(SitemapSeed.Source::text).toList();
        int depth = crawl.follow() == null ? 0 : crawl.follow().depth();
        String fetch = crawl.fetch() == null ? null : crawl.fetch().text();
        String fingerprint = Fingerprint.of(crawl.id(), url, scope, sources, depth, region, crawl.keep(), most,
                robotsAllow, fetch, crawl.revisit(), previous);
        String base = Fingerprint.of(crawl.id(), url, scope, sources, depth, region, crawl.keep(), most, robotsAllow,
                fetch, null, null);
        return new CrawlPlan(crawl, url, scope, List.copyOf(sitemaps), most, List.copyOf(robotsAllow), fingerprint,
                settings, previous, base);
    }

    // the scope of the crawl's within lines, filled in: each except starts with its within's prefix
    private static Scope scope(Crawl crawl, Filler fill, String of) {
        List<Scope.Line> lines = new ArrayList<>();
        for (int i = 0; i < crawl.within().size(); i++) {
            Within within = crawl.within().get(i);
            String prefix = fill.prefix(within.prefix(), "within[" + i + "].prefix", "the within " + (i + 1) + of);
            List<String> except = new ArrayList<>();
            for (int j = 0; j < within.except().size(); j++) {
                String the = "the except " + (j + 1) + " of the within " + (i + 1) + of;
                String excepted = fill.prefix(within.except().get(j), "within[" + i + "].except[" + j + "]", the);
                if (!excepted.startsWith(prefix)) {
                    throw new ExecutionException("crawl.not-a-prefix: The except " + (j + 1) + " of the within "
                            + (i + 1) + of + " does not start with the within's prefix: an except leaves out a part"
                            + " of its within");
                }
                except.add(excepted);
            }
            lines.add(new Scope.Line(prefix, except));
        }
        return new Scope(lines);
    }

    // the sitemaps the crawl names, filled in: each a URL of an origin of the scope, named once, or robots.txt's
    private static List<SitemapSeed.Source> sitemaps(Crawl crawl, Filler fill, Scope scope, String of) {
        List<SitemapSeed.Source> sitemaps = new ArrayList<>();
        Set<String> named = new LinkedHashSet<>();
        for (int k = 0; k < crawl.sitemaps().size(); k++) {
            SitemapSource written = crawl.sitemaps().get(k);
            if (!(written instanceof SitemapUrl(var value))) {
                sitemaps.add(SitemapSeed.Source.ROBOTS);
                continue;
            }
            String sitemap = CanonicalUrl.of(fill.url(value, "sitemaps[" + k + "]"));
            if (sitemap == null) {
                throw new ExecutionException("crawl.out-of-scope: The sitemap " + (k + 1) + of + " is no http or"
                        + " https URL a crawl can read");
            }
            if (!scope.origins().contains(CanonicalUrl.origin(sitemap))) {
                throw new ExecutionException("crawl.out-of-scope: The sitemap " + (k + 1) + of + " is of the origin "
                        + CanonicalUrl.origin(sitemap) + ", which is none of the scope's: "
                        + String.join(", ", scope.origins()));
            }
            if (!named.add(sitemap)) {
                throw new ExecutionException("model.duplicate-sitemap: The sitemap " + (k + 1) + of + " is a sitemap"
                        + " before it written another way: each is read once");
            }
            sitemaps.add(SitemapSeed.Source.of(sitemap));
        }
        return sitemaps;
    }

    // the prefixes of the crawl's robots allow, filled in: each reaches the scope, on a host the operator lists
    private static List<String> robotsAllow(Crawl crawl, Filler fill, Scope scope, CrawlSettings settings,
                                            String of) {
        List<String> robotsAllow = new ArrayList<>();
        for (int i = 0; i < crawl.robotsAllow().size(); i++) {
            String prefix = fill.prefix(crawl.robotsAllow().get(i), "robotsAllow[" + i + "]",
                    "the robots allow " + (i + 1) + of);
            if (!scope.overlaps(prefix)) {
                throw new ExecutionException("crawl.out-of-scope: The robots allow " + (i + 1) + of + " reaches"
                        + " nothing of the scope: it overrides robots only where the crawl fetches");
            }
            String host = URI.create(prefix).getHost();
            if (!RobotsRules.permitted(host, settings.overrideHosts())) {
                throw new ExecutionException("The robots allow " + (i + 1) + of + " is for the host " + host
                        + ", which the operator does not list in " + CrawlSettings.OVERRIDE_HOSTS + ": a text alone"
                        + " never overrides robots.txt");
            }
            robotsAllow.add(prefix);
        }
        return robotsAllow;
    }

    /**
     * The hosts of the scope's origins, in lower case: hosts the text writes, for the guard against addresses.
     *
     * @return the hosts
     */
    Set<String> hosts() {
        Set<String> hosts = new LinkedHashSet<>();
        scope.origins().forEach(origin -> hosts.add(URI.create(origin).getHost()));
        return hosts;
    }

    // fills a crawl's values in, a value that starts with / after the source's URL
    private record Filler(String crawl, String source, Values values, Map<String, Object> parameters) {

        String url(Value value, String field) {
            String filled = values.fillPublic(value, parameters, "the crawl " + crawl + "'s " + field);
            if (!filled.startsWith("/")) {
                return filled;
            }
            if (source == null) {
                throw new ExecutionException("check.no-source: A value of the crawl " + crawl + " starts with /, which"
                        + " is relative to the source, and the specification has no source");
            }
            return source + filled;
        }

        String prefix(Value value, String field, String the) {
            String filled = url(value, field);
            String canonical = filled.indexOf('#') >= 0 ? null : CanonicalUrl.of(filled);
            if (canonical == null) {
                throw new ExecutionException("crawl.not-a-prefix: The prefix of " + the + " is not an absolute http"
                        + " or https URL with a host, without user information and without a fragment");
            }
            return canonical;
        }
    }
}
