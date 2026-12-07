package io.descoped.dc.core;

import io.descoped.dc.core.CaseFault.Kind;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * What a run of made-up cases covered: how many cases had each shape and each kind of fault
 * ({@link GeneratedCase#features()}). A generator that quietly makes only simple cases fails the run: each shape and
 * each kind of fault must come at least {@link #AT_LEAST} times in the cases of the default run.
 */
final class CaseCoverage {

    /**
     * How many cases each shape and each kind of fault needs.
     */
    static final int AT_LEAST = 3;

    private final Map<String, Integer> counts = new TreeMap<>();
    private final List<String> required;

    /**
     * The count of the made-up cases of feeds.
     */
    CaseCoverage() {
        this(required());
    }

    private CaseCoverage(List<String> required) {
        this.required = List.copyOf(required);
    }

    /**
     * The count of the made-up crawls: each must come at least {@link #AT_LEAST} times with each line of a crawl, each
     * number of places, each kind of fault, and, as the reference says a run without the fault gives it, each outcome
     * of an entry, each fate of a link, and each outcome and form of a sitemap ({@link GeneratedCrawl#features()}).
     *
     * @return the count
     */
    static CaseCoverage ofCrawls() {
        List<String> required = new ArrayList<>(List.of(
                "sitemaps", "links", "sitemaps and links", "two origins", "except", "region", "keep",
                "pages at most", "override", "places 1", "places 4", "places 16",
                "robots overridden", "a redirect's final URL seen", "more than two batches", "a whole batch", "more than two batches of entries", "a stop in the seeding",
                "redirect crawl.left-scope", "redirect crawl.disallowed", "redirect redirect.loop",
                "redirect redirect.https-to-http", "too-large response.too-large"));
        Stream.of("stored", "not-kept", "noindex", "gone", "refused", "failed")
                .forEach(outcome -> required.add("outcome " + outcome));
        Stream.of("followed", "seen", "out-of-scope", "excepted", "disallowed", "too-deep", "nofollow", "cut",
                "not-a-url").forEach(fate -> required.add("fate " + fate));
        Stream.of("read", "gone", "out-of-scope", "disallowed", "too-deep", "cut", "urlset", "index", "text", "gzip")
                .forEach(sitemap -> required.add("sitemap " + sitemap));
        Stream.of(CrawlFault.Kind.values()).forEach(kind -> required.add("fault "
                + kind.name().toLowerCase(Locale.ROOT).replace('_', ' ')));
        return new CaseCoverage(required.stream().map(feature -> feature.startsWith("redirect ")
                || feature.startsWith("too-large") ? "outcome " + feature : feature).toList());
    }

    /**
     * Counts a case.
     *
     * @param generated the case
     */
    void count(GeneratedCase generated) {
        count(generated.features());
    }

    /**
     * Counts a made-up crawl.
     *
     * @param generated the crawl
     */
    void count(GeneratedCrawl generated) {
        count(generated.features());
    }

    private void count(List<String> features) {
        features.forEach(feature -> counts.merge(feature, 1, Integer::sum));
    }

    /**
     * The shapes and kinds of fault that came fewer than {@link #AT_LEAST} times, with their counts.
     *
     * @return the shapes and kinds, empty when every one came often enough
     */
    List<String> missing() {
        List<String> missing = new ArrayList<>();
        for (String feature : required) {
            int count = counts.getOrDefault(feature, 0);
            if (count < AT_LEAST) {
                missing.add(feature + " (" + count + ")");
            }
        }
        return missing;
    }

    /**
     * The count of each shape and kind of fault.
     *
     * @return the counts, by name
     */
    Map<String, Integer> counts() {
        return Map.copyOf(counts);
    }

    // every shape of part 1 of the comparison and every kind of fault of part 2, by the names of features()
    static List<String> required() {
        List<String> required = new ArrayList<>(List.of(
                "feed", "one get", "an empty page", "a short last page",
                "a page without its items field", "more than 8 entries",
                "paging by position", "paging by page", "ends at no next", "stop when",
                "split jq", "split xpath", "json-items", "xml-items",
                "store", "store with state", "item variable", "each in the item", "each in the document",
                "call argument of a variable", "source header", "function header", "source parameter",
                "retry while on the page", "retry while on the document", "accept codes", "accept when",
                "task limit",
                "several items fail at once on one thread", "several items fail at once on more threads"));
        Stream.of(0, 1, 2, 3, 4, 5).forEach(readAhead -> required.add("read-ahead " + readAhead));
        Stream.of("query", "regex", "sum").forEach(key -> {
            required.add("key " + key + " json");
            required.add("key " + key + " xml");
        });
        Stream.of(0, 1, 2, 3).forEach(depth -> required.add("depth " + depth));
        Stream.of("get", "post", "put", "delete").forEach(method -> required.add("document " + method));
        Stream.of("text", "form", "multipart").forEach(body -> required.add("body " + body));
        Stream.of("threads 1", "threads 2", "threads 4", "threads default").forEach(required::add);
        Stream.of(Kind.values()).filter(kind -> kind != Kind.NONE)
                .forEach(kind -> required.add("fault " + kind.name().toLowerCase(Locale.ROOT)));
        return required;
    }
}
