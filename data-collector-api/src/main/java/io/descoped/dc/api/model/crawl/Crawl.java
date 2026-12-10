package io.descoped.dc.api.model.crawl;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Login;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.core.ModelCollections;

import java.util.List;
import java.util.Objects;

/**
 * A function that crawls a web site: it starts at its URL, takes the entries of the sitemaps it names and the links of
 * its pages it follows, and fetches each URL of its scope once, through the host limiter and robots.txt, storing the
 * documents of the kinds it keeps.
 * A URL is in the scope when its canonical form starts with the canonical form of a {@link Within} and with none of
 * that one's excepts. A value that starts with {@code /} is the source's URL followed by it. A crawl takes no
 * parameters and is the only function of its specification.
 *
 * @param id          the function's id
 * @param url         the URL of the crawl's first entry
 * @param login       the id of the {@link Login} whose session its requests send, or {@code null} for none
 * @param fetch       the fetcher its entries are fetched through when they are HTML, or {@code null} for {@code http}:
 *                    then each entry is asked first with a {@code HEAD} through {@code http}, and only an HTML
 *                    answer, or a {@code 405} or {@code 501}, is fetched through it
 * @param within      the prefixes of the scope, in the order written; at least one
 * @param sitemaps    where its sitemaps come from, in the order they are read; empty only when it follows links
 * @param follow      the links it follows, or {@code null} when it follows none
 * @param keep        the kinds of document it stores, in the order written, each once; empty for every kind
 * @param pages       the most entries it fetches, at least 1, or {@code null} for the most the operator sets
 * @param revisit     the days a recrawl takes an entry of a sitemap whose {@code lastmod} is the same for unchanged
 *                    without asking for it, at least 1, or {@code null} when it asks for every entry
 * @param robotsAllow the prefixes whose URLs it fetches although robots.txt disallows them, in the order written
 */
public record Crawl(String id, Value url, String login, Fetch fetch, List<Within> within,
                    List<SitemapSource> sitemaps, FollowLinks follow, List<String> keep, Long pages, Long revisit,
                    List<Value> robotsAllow) implements Function {

    /**
     * Creates the crawl, with unmodifiable copies of its lists, in the order given.
     *
     * @param id          the function's id
     * @param url         the URL of its first entry
     * @param login       the id of the login, or {@code null}
     * @param fetch       the fetcher of its HTML entries, or {@code null}
     * @param within      the prefixes of the scope
     * @param sitemaps    where its sitemaps come from
     * @param follow      the links it follows, or {@code null}
     * @param keep        the kinds of document it stores
     * @param pages       the most entries, or {@code null}
     * @param revisit     the days of a recrawl's rest, or {@code null}
     * @param robotsAllow the prefixes of the override of robots.txt
     * @throws NullPointerException     if a part that is not optional is {@code null}, or a list holds {@code null}
     * @throws IllegalArgumentException if the id, the login or a kind is blank, a kind is written twice, there is no
     *                                  within, neither a source of sitemaps nor links to follow, or the most entries
     *                                  or the days of the revisit are below 1
     */
    public Crawl {
        ModelCollections.name(id, "id");
        Objects.requireNonNull(url, "url");
        ModelCollections.optionalName(login, "login");
        within = ModelCollections.list(within, "within");
        if (within.isEmpty()) {
            throw new IllegalArgumentException("within is empty");
        }
        sitemaps = ModelCollections.list(sitemaps, "sitemaps");
        if (sitemaps.isEmpty() && follow == null) {
            throw new IllegalArgumentException("sitemaps is empty, and the crawl follows no links");
        }
        keep = ModelCollections.uniqueNames(keep, "keep");
        if (pages != null && pages < 1) {
            throw new IllegalArgumentException("pages is below 1");
        }
        if (revisit != null && revisit < 1) {
            throw new IllegalArgumentException("revisit is below 1");
        }
        robotsAllow = ModelCollections.list(robotsAllow, "robotsAllow");
    }

    /**
     * None: a crawl takes no parameters.
     *
     * @return an empty list
     */
    @Override
    public List<String> parameters() {
        return List.of();
    }

    /**
     * {@code Crawl}.
     *
     * @return the kind
     */
    @Override
    public String kind() {
        return "Crawl";
    }

    /**
     * The id, the login, the fetcher, how many prefixes of the scope and sources of sitemaps it has, the links it
     * follows, the kinds it keeps, its most entries and the days of its revisit, without a URL or a prefix: each may read a parameter.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return kind() + "[id=" + id + (login == null ? "" : ", login=" + login)
                + (fetch == null ? "" : ", fetch=" + fetch.fetcher()) + ", within=" + within.size()
                + ", sitemaps=" + sitemaps.size() + (follow == null ? "" : ", follow=" + follow) + ", keep=" + keep + (pages == null ? "" : ", pages=" + pages)
                + (revisit == null ? "" : ", revisit=" + revisit)
                + ", robotsAllow=" + robotsAllow.size() + "]";
    }
}
