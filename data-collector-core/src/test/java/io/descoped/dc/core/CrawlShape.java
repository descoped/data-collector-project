package io.descoped.dc.core;

import io.descoped.dc.testkit.simulator.SimulatedSite;
import io.descoped.dc.testkit.simulator.SimulatedSite.Page;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * A made-up web site and the crawl of it that a made-up crawl runs ({@link CaseGenerator#crawl}): the lines of the
 * crawl's text, the {@code robots.txt} of each host, the sitemaps and the pages, and the places of the first run and of
 * its resume. A URL is written here in its canonical form; a page writes each link in a form of its own
 * ({@link PageLink#href}), with the canonical URL it leads to beside it ({@link PageLink#target}), so the reference
 * ({@link CrawlOracle}) resolves no URL itself.
 * <p>
 * The site's hosts are {@value #WWW} and {@value #FILES}; a link or a redirect may also lead to a host the site's host
 * does not answer for, or to a loopback, private or metadata address: none of them is in a crawl's scope, so none is
 * ever fetched.
 *
 * @param files          whether the scope has a second {@code within}, of {@value #FILES}
 * @param except         whether the first {@code within} excepts {@code /skip/}
 * @param sitemapSources where the sitemaps come from, in the order the text writes them: {@code robots}, or the
 *                       canonical URL of a sitemap
 * @param depth          the depth links are followed to; 0 when the crawl follows no links
 * @param region         whether the links are those of the page's {@code main} ({@code in css 'main'})
 * @param keep           whether the crawl keeps HTML and PDF only ({@code keep html, pdf})
 * @param most           the most entries, {@code pages at most}; 0 when the text says none
 * @param override       whether the text has {@code robots allow "/private/open/"}, on a host the operator lists
 * @param robots         the {@code robots.txt} of each origin that has one, by origin; another answers 404
 * @param sitemaps       the sitemaps, by canonical URL; another answers 404
 * @param pages          the pages, by canonical URL, the crawl's URL first; another answers 404
 * @param threads        the places of the first run ({@code data.collector.worker.threads})
 * @param resumeThreads  the places of the resume
 */
record CrawlShape(boolean files, boolean except, List<String> sitemapSources, int depth, boolean region, boolean keep,
                  int most, boolean override, Map<String, Robots> robots, Map<String, Sitemap> sitemaps,
                  Map<String, SitePage> pages, int threads, int resumeThreads) {

    static final String WWW = "https://www.site.test";
    static final String FILES = "https://files.site.test";
    static final String START = WWW + "/";
    static final String TOPIC = "site";
    static final String PAGES = TOPIC + "-pages";
    static final String ROBOTS = "robots";
    static final String OVERRIDE = WWW + "/private/open/";
    static final String EXCEPT = WWW + "/skip/";
    static final String DISALLOWED = "/private/";

    /**
     * The most bytes of a body: a page made larger ({@link SitePage#large}) is over it.
     */
    static final int MOST_BODY = 16_384;

    /**
     * The failed entries in a row that fail a run ({@code data.collector.crawl.failures-in-a-row}).
     */
    static final int FAILURES_IN_A_ROW = 3;

    /**
     * The most entries when the text says none ({@code data.collector.crawl.max-pages}).
     */
    static final int MAX_PAGES = 10_000;

    /**
     * The status that the text of a case with a block says is a block ({@code blocked when status}).
     */
    static final int BLOCK_STATUS = 418;

    CrawlShape {
        sitemapSources = List.copyOf(sitemapSources);
        robots = new LinkedHashMap<>(robots);
        sitemaps = new LinkedHashMap<>(sitemaps);
        pages = new LinkedHashMap<>(pages);
    }

    /**
     * A {@code robots.txt}.
     *
     * @param disallow the prefixes of paths it disallows to every agent
     * @param sitemaps the canonical URLs of its {@code Sitemap:} lines, in order
     */
    record Robots(List<String> disallow, List<String> sitemaps) {

        Robots {
            disallow = List.copyOf(disallow);
            sitemaps = List.copyOf(sitemaps);
        }

        String text() {
            StringBuilder text = new StringBuilder("User-agent: *\n");
            disallow.forEach(path -> text.append("Disallow: ").append(path).append('\n'));
            if (disallow.isEmpty()) {
                text.append("Disallow:\n");
            }
            sitemaps.forEach(url -> text.append("Sitemap: ").append(url).append('\n'));
            return text.toString();
        }
    }

    /**
     * The form of a sitemap.
     */
    enum Form {
        /**
         * A {@code urlset} of pages.
         */
        URLSET,
        /**
         * A {@code sitemapindex} of sitemaps.
         */
        INDEX,
        /**
         * A plain list of URLs, one a line.
         */
        TEXT
    }

    /**
     * A sitemap.
     *
     * @param form     its form
     * @param gzip     whether it is compressed with gzip
     * @param locs     its entries, in order: pages, or the sitemaps of an index; each as it is written
     * @param lastmods the {@code lastmod} of each entry of a {@code urlset}, or {@code null}
     */
    record Sitemap(Form form, boolean gzip, List<String> locs, List<String> lastmods) {

        Sitemap {
            locs = List.copyOf(locs);
            lastmods = new ArrayList<>(lastmods);
        }

        Page page() {
            StringBuilder content = new StringBuilder();
            switch (form) {
                case TEXT -> locs.forEach(loc -> content.append(loc).append('\n'));
                case INDEX -> {
                    content.append("<sitemapindex xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
                    locs.forEach(loc -> content.append("  <sitemap><loc>").append(loc).append("</loc></sitemap>\n"));
                    content.append("</sitemapindex>\n");
                }
                case URLSET -> {
                    content.append("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
                    for (int i = 0; i < locs.size(); i++) {
                        content.append("  <url><loc>").append(locs.get(i)).append("</loc>");
                        if (lastmods.get(i) != null) {
                            content.append("<lastmod>").append(lastmods.get(i)).append("</lastmod>");
                        }
                        content.append("</url>\n");
                    }
                    content.append("</urlset>\n");
                }
            }
            if (gzip) {
                return Page.gzip(content.toString());
            }
            return form == Form.TEXT ? Page.text(content.toString()) : Page.xml(content.toString());
        }

        Sitemap without(int entry) {
            List<String> fewer = new ArrayList<>(locs);
            List<String> fewerDates = new ArrayList<>(lastmods);
            fewer.remove(entry);
            fewerDates.remove(entry);
            return new Sitemap(form, gzip, fewer, fewerDates);
        }

        @Override
        public String toString() {
            return form.name().toLowerCase(java.util.Locale.ROOT) + (gzip ? " gzip " : " ") + locs;
        }
    }

    /**
     * A link of a page.
     *
     * @param href     the {@code href} as the page writes it
     * @param target   the canonical URL it leads to, or {@code null} when it is no URL of a crawl
     * @param nofollow whether its {@code rel} is {@code nofollow}
     * @param area     whether it is an {@code area} element, not an {@code a}
     */
    record PageLink(String href, String target, boolean nofollow, boolean area) {

        String html() {
            return area ? "<area href=\"" + href + "\" alt=\"l\">"
                    : "<a href=\"" + href + "\"" + (nofollow ? " rel=\"nofollow\"" : "") + ">l</a>";
        }

        @Override
        public String toString() {
            return (href.equals(target) ? href : href + " (" + target + ")") + (nofollow ? " nofollow" : "")
                    + (area ? " area" : "");
        }
    }

    /**
     * A page of the site: a document of a kind with its links and its directives, a status, or a redirect.
     *
     * @param status   its status: 200 for a document, a redirect's, or another
     * @param kind     the kind of a document: {@code html}, {@code pdf} or {@code text}
     * @param nav      the links in its {@code nav}, which a region of {@code main} leaves out
     * @param main     the links in its {@code main}
     * @param base     the {@code href} of its {@code base} element, or {@code null}
     * @param meta     the content of its robots meta element, or {@code null}
     * @param agent    the name of that element: {@code robots} or {@code data-collector}
     * @param xRobots  its {@code X-Robots-Tag}, or {@code null}
     * @param location the {@code Location} of a redirect, as written, or {@code null}
     * @param target   the canonical URL the redirect leads to, or {@code null}
     * @param large    whether its body is over the most a body may be
     */
    record SitePage(int status, String kind, List<PageLink> nav, List<PageLink> main, String base, String meta,
                    String agent, String xRobots, String location, String target, boolean large) {

        SitePage {
            nav = List.copyOf(nav);
            main = List.copyOf(main);
        }

        static SitePage status(int status) {
            return new SitePage(status, null, List.of(), List.of(), null, null, null, null, null, null, false);
        }

        static SitePage redirect(int status, String location, String target) {
            return new SitePage(status, null, List.of(), List.of(), null, null, null, null, location, target, false);
        }

        boolean isRedirect() {
            return location != null;
        }

        /**
         * The links in the page's order: those of its {@code nav}, then those of its {@code main}.
         *
         * @return the links
         */
        List<PageLink> links() {
            List<PageLink> links = new ArrayList<>(nav);
            links.addAll(main);
            return links;
        }

        SitePage withLinks(List<PageLink> nav, List<PageLink> main) {
            return new SitePage(status, kind, nav, main, base, meta, agent, xRobots, location, target, large);
        }

        /**
         * The body of a document, as the site sends it.
         *
         * @param url the page's URL
         * @return the body
         */
        byte[] body(String url) {
            String text = switch (kind) {
                case "pdf" -> "%PDF-1.7\n% " + url + "\n";
                case "text" -> "the text of " + url + "\n";
                default -> "<html><head><title>" + url + "</title>"
                        + (base == null ? "" : "<base href=\"" + base + "\">")
                        + (meta == null ? "" : "<meta name=\"" + agent + "\" content=\"" + meta + "\">")
                        + "</head><body><nav>" + nav.stream().map(PageLink::html).collect(Collectors.joining(" "))
                        + "</nav><main>" + main.stream().map(PageLink::html).collect(Collectors.joining(" "))
                        + "</main></body></html>";
            };
            if (!large) {
                return text.getBytes(StandardCharsets.UTF_8);
            }
            StringBuilder padded = new StringBuilder(text);
            while (padded.length() <= MOST_BODY + 1024) {
                padded.append("<!-- more of a large page -->\n");
            }
            return padded.toString().getBytes(StandardCharsets.UTF_8);
        }

        String contentType() {
            return switch (kind) {
                case "pdf" -> "application/pdf";
                case "text" -> "text/plain; charset=utf-8";
                default -> "text/html; charset=utf-8";
            };
        }

        Page page(String url) {
            if (isRedirect()) {
                return Page.redirect(status, location);
            }
            if (kind == null) {
                return Page.status(status);
            }
            Page page = new Page(status, contentType(), body(url), Map.of());
            return xRobots == null ? page : page.with("X-Robots-Tag", xRobots);
        }

        @Override
        public String toString() {
            if (isRedirect()) {
                return status + " to " + location + (location.equals(target) ? "" : " (" + target + ")");
            }
            if (kind == null) {
                return String.valueOf(status);
            }
            StringBuilder text = new StringBuilder(kind).append(large ? " large" : "");
            if (base != null) {
                text.append(" base ").append(base);
            }
            if (meta != null) {
                text.append(" meta ").append(agent).append("=").append(meta);
            }
            if (xRobots != null) {
                text.append(" X-Robots-Tag ").append(xRobots);
            }
            if (!nav.isEmpty()) {
                text.append(" nav ").append(nav);
            }
            if (!main.isEmpty()) {
                text.append(" main ").append(main);
            }
            return text.toString();
        }
    }

    /**
     * The origins of the scope, in the order written.
     *
     * @return the origins
     */
    List<String> origins() {
        return files ? List.of(WWW, FILES) : List.of(WWW);
    }

    /**
     * The text of the crawl's specification.
     *
     * @param blocks whether the source's limits say that {@value #BLOCK_STATUS} is a block
     * @return the text
     */
    String text(boolean blocks) {
        StringBuilder lines = new StringBuilder();
        lines.append("    within \"/\"").append(except ? " except \"/skip/\"" : "").append('\n');
        if (files) {
            lines.append("    within \"").append(FILES).append("/\"\n");
        }
        if (!sitemapSources.isEmpty()) {
            lines.append("    sitemaps from ").append(sitemapSources.stream()
                    .map(source -> ROBOTS.equals(source) ? ROBOTS
                            : "\"" + (source.startsWith(WWW) ? source.substring(WWW.length()) : source) + "\"")
                    .collect(Collectors.joining(", "))).append('\n');
        }
        if (depth > 0) {
            lines.append("    follow links").append(region ? " in css 'main'" : "").append(" to depth ").append(depth)
                    .append('\n');
        }
        if (keep) {
            lines.append("    keep html, pdf\n");
        }
        if (most > 0) {
            lines.append("    pages at most ").append(most).append('\n');
        }
        if (override) {
            lines.append("    robots allow \"/private/open/\"\n");
        }
        String source = blocks ? """
                  source "%s" {
                    limits {
                      blocked when status %d
                    }
                  }
                """.formatted(WWW, BLOCK_STATUS) : "  source \"" + WWW + "\"\n";
        return """
                specification S "a made-up crawl" {
                  uses api 1, crawl 1%s
                  topic "%s"
                %s  crawl site "/" {
                %s  }
                }
                """.formatted(region ? ", css 1" : "", TOPIC, source, lines);
    }

    /**
     * Lays the site out on the simulated site: every {@code robots.txt}, sitemap and page.
     *
     * @param site  the simulated site, reset
     * @param pages the pages, as the run sees them
     */
    void layOut(SimulatedSite site, Map<String, SitePage> pages) {
        robots.forEach((origin, file) -> site.page(origin + "/robots.txt", Page.text(file.text())));
        sitemaps.forEach((url, sitemap) -> site.page(url, sitemap.page()));
        pages.forEach((url, page) -> site.page(url, page.page(url)));
    }

    /**
     * The shape with other pages.
     *
     * @param other the pages
     * @return the shape
     */
    CrawlShape withPages(Map<String, SitePage> other) {
        return new CrawlShape(files, except, sitemapSources, depth, region, keep, most, override, robots, sitemaps,
                other, threads, resumeThreads);
    }

    CrawlShape withSitemaps(List<String> sources, Map<String, Sitemap> other) {
        return new CrawlShape(files, except, sources, depth, region, keep, most, override, robots, other, pages,
                threads, resumeThreads);
    }

    /**
     * The site, its crawl's lines and its pages, as a failure shows them.
     *
     * @return the text
     */
    String describe() {
        StringBuilder text = new StringBuilder();
        text.append("  places ").append(threads).append(", the resume's ").append(resumeThreads).append('\n');
        robots.forEach((origin, file) -> text.append("  ").append(origin).append("/robots.txt disallow ")
                .append(file.disallow()).append(" sitemaps ").append(file.sitemaps()).append('\n'));
        sitemaps.forEach((url, sitemap) -> text.append("  ").append(url).append(": ").append(sitemap).append('\n'));
        pages.forEach((url, page) -> text.append("  ").append(url).append(": ").append(page).append('\n'));
        return text.toString();
    }
}
