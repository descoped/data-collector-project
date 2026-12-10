package io.descoped.dc.core.crawl;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * The fingerprint of a crawl: 16 hex digits of a SHA-256 over its id, the rule of its records, and its values as a run
 * fills them in, each canonical: its URL, every {@code within} and {@code except}, where its sitemaps come from, the
 * links it follows (its depth and the query of its region), the kinds it keeps, its most entries N, every
 * {@code robots allow}, the fetcher of its HTML pages as the text writes it, when it is not {@code http} (a page a
 * browser renders has other links), and the name of its login, when it has one (another login may see other pages);
 * and, of a run that has them, the days of its {@code revisit after} and the topic of
 * the earlier crawl it compares with. Any of them changes the frontier or the stream, so a run
 * resumes a crawl's topic only when its fingerprint is the topic's: a resumed crawl is the same crawl.
 *
 * <p>The crawl's values are given once, and both fingerprints a run needs come from them: the {@link #base() base}, which
 * a commit record carries and a recrawl compares with, and the {@link #full(Long, String) full} one, which a page mark
 * carries and a resume compares with.
 *
 * @param crawl       the id of the crawl
 * @param url         its URL, canonical
 * @param scope       its scope, canonical
 * @param sitemaps    where its sitemaps come from, in order: {@code robots}, or a sitemap's canonical URL
 * @param follow      the depth it follows links to, or 0 when it follows none
 * @param region      the language and the text of the query of the region of its links, or {@code null}
 * @param keep        the kinds it keeps, in order; empty for every kind
 * @param most        its most entries, N
 * @param robotsAllow its override's prefixes, canonical, in order
 * @param fetch       the fetcher of its HTML pages and its options as the text writes them, or {@code null} for
 *                    {@code http}
 * @param login       the name of its login, or {@code null} for none
 */
public record Fingerprint(String crawl, String url, Scope scope, List<String> sitemaps, int follow, String region,
                          List<String> keep, long most, List<String> robotsAllow, String fetch, String login) {

    private static final int DIGITS = 16;

    /**
     * The fingerprint of the crawl's values alone, without a run's revisit and earlier topic.
     *
     * @return 16 lower-case hex digits
     */
    public String base() {
        return full(null, null);
    }

    /**
     * The crawl by its id and its base fingerprint only: its fetcher's options may name settings and secrets, which dc
     * never shows.
     *
     * @return the id and the base fingerprint
     */
    @Override
    public String toString() {
        return "Fingerprint[crawl=" + crawl + ", base=" + base() + "]";
    }

    /**
     * The fingerprint of a run of the crawl, with the run's revisit and earlier topic.
     *
     * @param revisit  the days of its {@code revisit after}, or {@code null}
     * @param previous the topic of the earlier crawl it compares with, or {@code null}
     * @return 16 lower-case hex digits
     */
    public String full(Long revisit, String previous) {
        StringBuilder text = new StringBuilder();
        line(text, "crawl", crawl);
        line(text, "rule", String.valueOf(CanonicalUrl.RULE));
        line(text, "url", url);
        for (Scope.Line within : scope.lines()) {
            line(text, "within", within.prefix());
            within.except().forEach(except -> line(text, "except", except));
        }
        sitemaps.forEach(sitemap -> line(text, "sitemap", sitemap));
        if (follow > 0) {
            line(text, "follow", String.valueOf(follow));
        }
        if (region != null) {
            line(text, "follow-in", region);
        }
        keep.forEach(kind -> line(text, "keep", kind));
        line(text, "pages", String.valueOf(most));
        robotsAllow.forEach(prefix -> line(text, "robots-allow", prefix));
        if (fetch != null) {
            // an option's text may hold a tab or a line break: escaped, so that two fetches never write one line
            line(text, "fetch", fetch.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
                    .replace("\r", "\\r"));
        }
        if (login != null) {
            line(text, "login", login);
        }
        if (revisit != null) {
            line(text, "revisit", String.valueOf(revisit));
        }
        if (previous != null) {
            line(text, "previous", previous);
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.toString().getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest).substring(0, DIGITS);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }

    // one value a line: a name, a tab and the value, whose canonical form holds no tab or line break
    private static void line(StringBuilder text, String name, String value) {
        text.append(name).append('\t').append(value).append('\n');
    }
}
