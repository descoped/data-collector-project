package io.descoped.dc.core.crawl;

import java.util.ArrayList;
import java.util.List;

/**
 * The filters of a page's links that do not depend on the frontier, which a crawl runs as soon as it has read the page:
 * each {@code href} resolved against the page's base and in canonical form ({@link Links.Fate#NOT_A_URL} when it has
 * none), then the scope ({@link Links.Fate#OUT_OF_SCOPE}, or {@link Links.Fate#EXCEPTED}), then {@code nofollow}, the
 * link's or the page's ({@link Links.Fate#NOFOLLOW}), then {@code robots.txt} ({@link Links.Fate#DISALLOWED}). A link
 * that passes them waits for the frontier ({@link Candidate#fate()} {@code null}), which the crawl asks in F's order
 * when the page's entry is released: seen, too deep, or cut. Thread-safe: it reads rules that are set before the
 * crawl's threads start.
 */
public final class LinkFilter {

    private final Scope scope;
    private final RobotsRules robots;

    /**
     * The filters of a crawl.
     *
     * @param scope  its scope
     * @param robots its robots rules, with every origin's file added
     */
    public LinkFilter(Scope scope, RobotsRules robots) {
        this.scope = scope;
        this.robots = robots;
    }

    /**
     * A link after the filters.
     *
     * @param url        its canonical URL, or {@code null} when it has none
     * @param fate       its fate, or {@code null} when the frontier decides it
     * @param overridden whether its origin's {@code robots.txt} disallows it and the override lets it through
     */
    public record Candidate(String url, Links.Fate fate, boolean overridden) {
    }

    /**
     * The base of a page's links: its {@code <base href>} resolved against the URL the page was fetched from, or that
     * URL when it has none, or one that is no URL.
     *
     * @param page the canonical URL the page was fetched from, after redirects
     * @param base the {@code href} of its first {@code base} element, or {@code null}
     * @return the base, canonical
     */
    public static String base(String page, String base) {
        String resolved = base == null ? null : CanonicalUrl.resolve(page, base);
        return resolved == null ? page : resolved;
    }

    /**
     * Filters the links of a page.
     *
     * @param base     the base of its links ({@link #base})
     * @param links    its links, in its order
     * @param nofollow whether its links are not followed: its directives say {@code nofollow}, and no override lifts
     *                 them
     * @param lifted   whether an override lifts the page's {@code nofollow}s, its links' among them
     * @return each link after the filters, in the page's order
     */
    public List<Candidate> filter(String base, List<HtmlLinks.Link> links, boolean nofollow, boolean lifted) {
        List<Candidate> candidates = new ArrayList<>(links.size());
        for (HtmlLinks.Link link : links) {
            candidates.add(filter(base, link, nofollow || link.nofollow() && !lifted));
        }
        return candidates;
    }

    /**
     * Filters the links of an unchanged page again, as the record of an earlier crawl of the same values lists them: each
     * URL as it is, with the scope and the {@code robots.txt} of now. A link that had the fate {@code nofollow} keeps it;
     * the frontier decides the others anew.
     *
     * @param listed   the links the earlier record lists, in the page's order
     * @param nofollow whether its links are not followed now: the answer's directives say {@code nofollow}, and no
     *                 override lifts them
     * @return each link after the filters, in the page's order
     */
    public List<Candidate> again(List<Links.Link> listed, boolean nofollow) {
        List<Candidate> candidates = new ArrayList<>(listed.size());
        for (Links.Link link : listed) {
            candidates.add(link.url() == null ? new Candidate(null, Links.Fate.NOT_A_URL, false)
                    : filter(link.url(), new HtmlLinks.Link(link.url(), false),
                    nofollow || link.fate() == Links.Fate.NOFOLLOW));
        }
        return candidates;
    }

    private Candidate filter(String base, HtmlLinks.Link link, boolean nofollow) {
        String url = CanonicalUrl.resolve(base, link.href());
        if (url == null) {
            return new Candidate(null, Links.Fate.NOT_A_URL, false);
        }
        if (!scope.contains(url)) {
            return new Candidate(url, scope.excepts(url) ? Links.Fate.EXCEPTED : Links.Fate.OUT_OF_SCOPE, false);
        }
        if (nofollow) {
            return new Candidate(url, Links.Fate.NOFOLLOW, false);
        }
        return switch (robots.check(url)) {
            case DISALLOWED -> new Candidate(url, Links.Fate.DISALLOWED, false);
            case OVERRIDDEN -> new Candidate(url, null, true);
            case ALLOWED -> new Candidate(url, null, false);
        };
    }
}
