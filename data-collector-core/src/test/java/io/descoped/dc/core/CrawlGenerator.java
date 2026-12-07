package io.descoped.dc.core;

import io.descoped.dc.core.CrawlShape.Form;
import io.descoped.dc.core.CrawlShape.PageLink;
import io.descoped.dc.core.CrawlShape.Robots;
import io.descoped.dc.core.CrawlShape.SitePage;
import io.descoped.dc.core.CrawlShape.Sitemap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

import static io.descoped.dc.core.CrawlShape.FILES;
import static io.descoped.dc.core.CrawlShape.START;
import static io.descoped.dc.core.CrawlShape.WWW;

/**
 * Makes the site and the crawl of a made-up crawl from its randomness ({@link CaseGenerator#crawl}): a graph of pages
 * on one or two hosts that link each other (cycles, a link twice, a link to the page itself), with what a crawl must
 * take apart: links out of the scope and under an except, to loopback, private and metadata addresses, links that are
 * no URL, {@code rel="nofollow"}, a {@code base}, robots meta elements and {@code X-Robots-Tag}s, pages of every kind,
 * 404 and 410, refusals, a 500 now and then, redirects in the scope, out of it, where {@code robots.txt} disallows, to
 * {@code http}, in a loop and in a chain, and pages over the most a body may be; a {@code robots.txt} that disallows
 * {@code /private/} and lists sitemaps, and sitemaps of every form: a {@code urlset}, an index, nested indexes to past
 * the deepest that is read, a plain list, gzip, one that is gone, one out of the scope, one under {@code /private/},
 * with entries twice, on another host, out of the scope and disallowed.
 * <p>
 * A page's links are written in many forms (absolute, from the root, relative to the page or its {@code base}, with a
 * fragment, the host in upper case, the default port) beside the canonical URL each leads to. At most two pages answer
 * 500, so that a run without a fault never meets {@value CrawlShape#FAILURES_IN_A_ROW} failed entries in a row from
 * them alone, unless redirects lead to them too.
 */
final class CrawlGenerator {

    /**
     * The most pages of a site, the crawl's URL left out, is about one and a half times this.
     */
    static final int MOST_PAGES = 80;

    /**
     * The share, in percent, of the sites that are large: {@value #MOST_PAGES} pages, give or take half, with more links
     * a page.
     */
    static final int LARGE_SITES = 25;

    private static final int[] PLACES = {1, 4, 16};
    private static final int[] REDIRECTS = {301, 302, 303, 307, 308};
    private static final List<String> OUTSIDE = List.of("https://elsewhere.test/x", "http://www.site.test/p1",
            "http://169.254.169.254/latest/meta-data/", "http://127.0.0.1/admin", "https://10.0.0.8/",
            "https://192.168.1.1/router", FILES + "/f0", "https://www.site.test.elsewhere.test/");
    private static final List<String> NOT_URLS = List.of("mailto:info@site.test", "javascript:void(0)",
            "tel:+4712345678", "ftp://www.site.test/p1", "https://user@www.site.test/p1");
    private static final List<String> META = List.of("noindex", "nofollow", "none", "noindex, nofollow",
            "index, follow");
    private static final List<String> X_ROBOTS = List.of("noindex", "nofollow", "none", "data-collector: noindex",
            "data-collector: nofollow", "otherbot: noindex, nofollow");

    private final SplittableRandom random;
    private final List<String> urls = new ArrayList<>();
    private boolean files;
    private boolean except;
    private boolean override;
    private boolean large;
    private boolean region;
    private int failing;

    private CrawlGenerator(SplittableRandom random) {
        this.random = random;
    }

    /**
     * A site and its crawl.
     *
     * @param random the randomness of the case
     * @return the shape
     */
    static CrawlShape shape(SplittableRandom random) {
        return new CrawlGenerator(random).shape();
    }

    /**
     * The fault of a crawl's first run, placed by what the reference says a run without it gives: an entry limit
     * inside F, a stop at one of the requests the site gets, a block at an entry of {@value CrawlShape#WWW} (whose
     * limits then say the status is a block), or a run of entries next to each other in F that answer 500. A crawl too
     * small for its fault has none.
     *
     * @param shape  the site and the crawl
     * @param random the randomness of the case
     * @return the fault
     */
    static CrawlFault fault(CrawlShape shape, SplittableRandom random) {
        CrawlOracle.Simulation plain = CrawlOracle.plain(shape);
        List<String> frontier = plain.frontier();
        int entries = plain.stream().size();
        int r = random.nextInt(100);
        if (r < 25) {
            return entries < 2 ? CrawlFault.NONE
                    : new CrawlFault(CrawlFault.Kind.ENTRY_LIMIT, 1 + random.nextInt(entries - 1), List.of());
        }
        if (r < 55) {
            return new CrawlFault(CrawlFault.Kind.STOP, 1 + random.nextInt(Math.max(1, plain.requests())), List.of());
        }
        if (r < 75) {
            List<String> www = frontier.subList(Math.min(1, entries), entries).stream()
                    .filter(url -> url.startsWith(WWW + "/")).toList();
            return www.isEmpty() ? CrawlFault.NONE : new CrawlFault(CrawlFault.Kind.BLOCK, 0,
                    List.of(www.get(random.nextInt(www.size()))));
        }
        if (entries == 0) {
            return CrawlFault.NONE;
        }
        int start = random.nextInt(entries);
        int count = CrawlShape.FAILURES_IN_A_ROW + random.nextInt(3);
        return new CrawlFault(CrawlFault.Kind.FAILING_RUN, 0,
                frontier.subList(start, Math.min(start + count, entries)));
    }

    private CrawlShape shape() {
        files = chance(35);
        except = chance(35);
        override = chance(20);
        // a quarter of the sites are large, with more links a page, followed to depth 2 or 3: F of several batches
        large = chance(LARGE_SITES);
        int depth = large ? 2 + random.nextInt(2) : chance(80) ? 1 + random.nextInt(3) : 0;
        region = depth > 0 && chance(20);
        boolean keep = chance(25);
        int count = large ? MOST_PAGES / 2 + random.nextInt(MOST_PAGES) : 2 + random.nextInt(1 + random.nextInt(40));
        urls.add(START);
        for (int i = 1; i <= count; i++) {
            urls.add(url(i));
        }
        Map<String, SitePage> pages = new LinkedHashMap<>();
        for (String url : urls) {
            pages.put(url, page(url));
        }
        Map<String, Robots> robots = new LinkedHashMap<>();
        // an override is of a robots.txt that disallows
        if (override || chance(75)) {
            robots.put(WWW, new Robots(override || chance(85) ? List.of(CrawlShape.DISALLOWED) : List.of(),
                    List.of()));
        }
        if (chance(50)) {
            robots.put(FILES, new Robots(List.of(CrawlShape.DISALLOWED), List.of()));
        }
        Map<String, Sitemap> sitemaps = new LinkedHashMap<>();
        List<String> sources = new ArrayList<>();
        if (depth == 0 || chance(55)) {
            sitemaps(robots, sitemaps, sources);
        }
        int most = chance(20) ? 1 + random.nextInt(count + 2) : 0;
        return new CrawlShape(files, except, sources, depth, region, keep, most, override, robots, sitemaps, pages,
                PLACES[random.nextInt(PLACES.length)], PLACES[random.nextInt(PLACES.length)]);
    }

    // the URL of the i-th page: mostly in the root folder of www, some in folders, under /private/ (and its open
    // part, which the override takes), under the except, and on the file host
    private String url(int i) {
        int r = random.nextInt(100);
        if (r < 45) {
            return WWW + "/p" + i;
        }
        if (r < 58) {
            return WWW + "/a/p" + i;
        }
        if (r < 66) {
            return WWW + "/b/p" + i;
        }
        if (r < 74) {
            return WWW + (override && r >= 70 ? "/private/open/p" : "/private/p") + i;
        }
        if (r < 80) {
            return WWW + "/private/open/p" + i;
        }
        if (r < 86) {
            return WWW + "/skip/p" + i;
        }
        return FILES + (chance(20) ? "/private/f" : "/f") + i;
    }

    private SitePage page(String url) {
        if (url.equals(START)) {
            return html(url, large ? 10 + random.nextInt(20) : 4 + random.nextInt(16));
        }
        int r = random.nextInt(100);
        if (r < 58) {
            return html(url, random.nextInt(1 + random.nextInt(large ? 24 : 14)));
        }
        if (r < 65) {
            return document("pdf");
        }
        if (r < 71) {
            return document("text");
        }
        if (r < 75) {
            return SitePage.status(404);
        }
        if (r < 77) {
            return SitePage.status(410);
        }
        if (r < 79) {
            return SitePage.status(random.nextBoolean() ? 400 : 451);
        }
        if (r < 81 && failing < 2) {
            failing++;
            return SitePage.status(500);
        }
        if (r < 93) {
            return redirect(url);
        }
        if (r < 96) {
            SitePage padded = html(url, 1);
            return new SitePage(200, "html", padded.nav(), padded.main(), null, null, null, null, null, null, true);
        }
        return html(url, random.nextInt(4));
    }

    private SitePage document(String kind) {
        String xRobots = chance(10) ? X_ROBOTS.get(random.nextInt(X_ROBOTS.size())) : null;
        return new SitePage(200, kind, List.of(), List.of(), null, null, null, xRobots, null, null, false);
    }

    // an HTML page with links, in its nav (which a region of main leaves out) and its main; a base, a robots meta
    // element and an X-Robots-Tag now and then
    private SitePage html(String url, int count) {
        String origin = CrawlOracle.origin(url);
        String base = chance(10) ? (url.startsWith(WWW) ? (random.nextBoolean() ? "/a/" : "/b/") : "/") : null;
        String folder = base != null ? origin + base : url.substring(0, url.lastIndexOf('/') + 1);
        List<PageLink> nav = new ArrayList<>();
        List<PageLink> main = new ArrayList<>();
        List<PageLink> all = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            PageLink link = link(url, folder, all);
            all.add(link);
            (region && chance(30) ? nav : main).add(link);
        }
        String meta = chance(12) ? META.get(random.nextInt(META.size())) : null;
        String agent = random.nextBoolean() ? "robots" : "data-collector";
        String xRobots = chance(5) ? X_ROBOTS.get(random.nextInt(X_ROBOTS.size())) : null;
        return new SitePage(200, "html", nav, main, base, meta, agent, xRobots, null, null, false);
    }

    // a link of a page: to a page of the site, the page itself, a page the site does not have, out of the scope, no
    // URL, or one the page has already
    private PageLink link(String page, String folder, List<PageLink> before) {
        int r = random.nextInt(100);
        boolean nofollow = chance(8);
        if (r < 64) {
            return written(urls.get(random.nextInt(urls.size())), folder, nofollow);
        }
        if (r < 70) {
            return written(WWW + "/missing" + random.nextInt(4), folder, nofollow);
        }
        if (r < 79) {
            String outside = OUTSIDE.get(random.nextInt(OUTSIDE.size()));
            return new PageLink(outside, outside, nofollow, false);
        }
        if (r < 85) {
            return new PageLink(NOT_URLS.get(random.nextInt(NOT_URLS.size())), null, nofollow, false);
        }
        if (r < 92 || before.isEmpty()) {
            return written(page, folder, nofollow);
        }
        return before.get(random.nextInt(before.size()));
    }

    // a link to a URL in one of the forms that lead to it from a page whose links resolve against a folder
    private PageLink written(String target, String folder, boolean nofollow) {
        String origin = CrawlOracle.origin(target);
        String path = target.substring(origin.length());
        boolean same = folder.startsWith(origin + "/");
        String name = path.substring(path.lastIndexOf('/') + 1);
        List<String> forms = new ArrayList<>(List.of(target, target + "#part"));
        forms.add(origin.toUpperCase(java.util.Locale.ROOT) + path);
        forms.add(origin + ":443" + path);
        if (same) {
            forms.add(path);
            forms.add(path + "#top");
            if (!name.isEmpty() && (origin + path).equals(folder + name)) {
                forms.add(name);
                forms.add("./" + name);
            }
            String parent = folder.substring(0, folder.lastIndexOf('/', folder.length() - 2) + 1);
            if (!name.isEmpty() && parent.length() > origin.length() && (origin + path).equals(parent + name)) {
                forms.add("../" + name);
            }
        }
        boolean area = chance(5) && !nofollow;
        return new PageLink(forms.get(random.nextInt(forms.size())), target, nofollow, area);
    }

    // a redirect: to a page of the site (itself, a redirect, so a chain or a loop), out of the scope, to an address
    // dc must not reach, to http, where robots.txt disallows, under the except
    private SitePage redirect(String url) {
        int status = REDIRECTS[random.nextInt(REDIRECTS.length)];
        int r = random.nextInt(100);
        String target;
        if (r < 8) {
            target = url;
        } else if (r < 55) {
            target = urls.get(random.nextInt(urls.size()));
        } else if (r < 63) {
            target = "https://elsewhere.test/moved";
        } else if (r < 69) {
            target = "http://169.254.169.254/latest/meta-data/";
        } else if (r < 74) {
            target = "https://169.254.169.254/latest/meta-data/";
        } else if (r < 84) {
            target = WWW + "/private/moved";
        } else if (r < 92) {
            target = WWW + "/skip/moved";
        } else {
            target = "http://www.site.test/p1";
        }
        String origin = CrawlOracle.origin(target);
        String location = target.startsWith("https:") && origin.equals(CrawlOracle.origin(url)) && random.nextBoolean()
                ? target.substring(origin.length()) : target;
        return SitePage.redirect(status, location, target);
    }

    // the sitemaps: one main sitemap that robots.txt lists or the text names, an index now and then, with children of
    // every form; another the text names; and the file host's
    private void sitemaps(Map<String, Robots> robots, Map<String, Sitemap> sitemaps, List<String> sources) {
        String main;
        if (chance(35)) {
            main = WWW + "/sitemap-index.xml";
            List<String> children = new ArrayList<>();
            int count = 1 + random.nextInt(4);
            for (int i = 0; i < count; i++) {
                children.add(child(i, sitemaps));
            }
            sitemaps.put(main, new Sitemap(Form.INDEX, false, children, nulls(children.size())));
        } else {
            main = WWW + "/sitemap.xml";
            sitemaps.put(main, urlset(WWW, false));
        }
        Robots www = robots.get(WWW);
        if (www != null && chance(70)) {
            robots.put(WWW, new Robots(www.disallow(), List.of(main)));
            sources.add(CrawlShape.ROBOTS);
        } else {
            sources.add(main);
        }
        if (chance(30)) {
            int r = random.nextInt(3);
            String named = r == 0 ? WWW + "/sitemap-extra.txt" : r == 1 ? WWW + "/private/sitemap-named.xml"
                    : WWW + "/sitemap-missing.xml";
            if (r == 0) {
                Sitemap list = urlset(WWW, false);
                sitemaps.put(named, new Sitemap(Form.TEXT, chance(30), list.locs(), nulls(list.locs().size())));
            } else if (r == 1) {
                sitemaps.put(named, urlset(WWW, false));
            }
            sources.add(named);
        }
        if (files && chance(40)) {
            String filesMap = FILES + "/sitemap.xml";
            sitemaps.put(filesMap, urlset(FILES, chance(30)));
            Robots file = robots.getOrDefault(FILES, new Robots(List.of(), List.of()));
            robots.put(FILES, new Robots(file.disallow(), List.of(filesMap)));
            if (!sources.contains(CrawlShape.ROBOTS)) {
                sources.addFirst(CrawlShape.ROBOTS);
            }
        }
    }

    // a sitemap of an index: a urlset, gzip or not, a plain list, one that is gone, one out of the scope, one under
    // /private/, or an index that nests to past the deepest that is read
    private String child(int i, Map<String, Sitemap> sitemaps) {
        int r = random.nextInt(100);
        if (r < 40) {
            String url = WWW + "/sitemap-" + i + (r < 20 ? ".xml" : ".xml.gz");
            sitemaps.put(url, urlset(WWW, r >= 20));
            return url;
        }
        if (r < 55) {
            String url = WWW + "/sitemap-" + i + ".txt";
            Sitemap list = urlset(WWW, false);
            sitemaps.put(url, new Sitemap(Form.TEXT, false, list.locs(), nulls(list.locs().size())));
            return url;
        }
        if (r < 65) {
            return WWW + "/sitemap-gone-" + i + ".xml";
        }
        if (r < 72) {
            return "https://elsewhere.test/sitemap.xml";
        }
        if (r < 80) {
            String url = WWW + "/private/sitemap-" + i + ".xml";
            sitemaps.put(url, urlset(WWW, false));
            return url;
        }
        String deep = WWW + "/sitemap-deep-" + i + ".xml";
        String deeper = WWW + "/sitemap-deeper-" + i + ".xml";
        String deepest = WWW + "/sitemap-deepest-" + i + ".xml";
        sitemaps.put(deep, new Sitemap(Form.INDEX, false, List.of(deeper, WWW + "/sitemap-more-" + i + ".xml"),
                nulls(2)));
        sitemaps.put(deeper, new Sitemap(Form.INDEX, false, List.of(deepest), nulls(1)));
        sitemaps.put(deepest, urlset(WWW, false));
        sitemaps.put(WWW + "/sitemap-more-" + i + ".xml", urlset(WWW, false));
        return deep;
    }

    // the entries of a urlset of a host: pages of the site, some twice, some on the other host, out of the scope, a
    // page the site does not have, with a lastmod now and then
    private Sitemap urlset(String host, boolean gzip) {
        List<String> locs = new ArrayList<>();
        List<String> lastmods = new ArrayList<>();
        int count = random.nextInt(urls.size() + 3);
        for (int i = 0; i < count; i++) {
            int r = random.nextInt(100);
            String loc;
            if (r < 70) {
                List<String> own = urls.stream().filter(url -> url.startsWith(host)).toList();
                loc = own.isEmpty() ? host + "/missing-in-sitemap" : own.get(random.nextInt(own.size()));
            } else if (r < 78 && !locs.isEmpty()) {
                loc = locs.get(random.nextInt(locs.size()));
            } else if (r < 85) {
                loc = (host.equals(WWW) ? FILES + "/f1" : WWW + "/p1");
            } else if (r < 92) {
                loc = "https://elsewhere.test/s" + i;
            } else {
                loc = host + "/missing-in-sitemap";
            }
            locs.add(loc);
            lastmods.add(chance(30) ? "2026-11-" + (10 + random.nextInt(19)) : null);
        }
        return new Sitemap(Form.URLSET, gzip, locs, lastmods);
    }

    private static List<String> nulls(int count) {
        List<String> nulls = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            nulls.add(null);
        }
        return nulls;
    }

    private boolean chance(int percent) {
        return random.nextInt(100) < percent;
    }
}
