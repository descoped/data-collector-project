package io.descoped.dc.dsl.crawl;

import io.descoped.dc.dsl.api.ApiFeature;
import io.descoped.dc.dsl.api.ApiGrammar;
import io.descoped.dc.dsl.core.Features;
import io.descoped.dc.dsl.language.Block;
import io.descoped.dc.dsl.language.CoreFeature;
import io.descoped.dc.dsl.language.DiagnosticCode;
import io.descoped.dc.dsl.language.Feature;
import io.descoped.dc.dsl.language.Version;
import io.descoped.dc.dsl.language.Word;

import java.util.List;

import static io.descoped.dc.dsl.language.Part.choice;
import static io.descoped.dc.dsl.language.Part.keyword;
import static io.descoped.dc.dsl.language.Part.opens;
import static io.descoped.dc.dsl.language.Part.option;
import static io.descoped.dc.dsl.language.Part.repeat;
import static io.descoped.dc.dsl.language.Part.slot;
import static io.descoped.dc.dsl.language.WordBuilder.word;

/**
 * The feature {@code crawl 1}: crawling a web site. A crawl is a function that starts at its URL, takes the URLs of
 * the sitemaps it names and the links of its pages it follows, fetches each document of its scope once and stores the
 * kinds it keeps. It builds on
 * {@code api}: the source, its headers and its limits are {@code api}'s, so a text with a crawl names {@code api} too.
 * Its block takes one word of {@code api}, {@code fetch}: the fetcher of its HTML pages; {@code auth} adds its
 * {@code auth} line to it.
 */
public final class CrawlFeature {

    /**
     * The name of the feature.
     */
    public static final String NAME = "crawl";

    /**
     * The version of the feature.
     */
    public static final Version VERSION = Version.of(1);

    /**
     * The word of a crawl, and the name of its block.
     */
    public static final String CRAWL = "crawl";

    /**
     * The word of a prefix of the scope: <code>within "/" except "/login"</code>.
     */
    public static final String WITHIN = "within";

    /**
     * The keyword of the prefixes a {@code within} leaves out.
     */
    public static final String EXCEPT = "except";

    /**
     * The word of where the sitemaps come from: <code>sitemaps from robots, "/sitemap.xml"</code>.
     */
    public static final String SITEMAPS = "sitemaps";

    /**
     * The keyword after {@code sitemaps from} that stands for the {@code Sitemap:} lines of the robots.txt of each
     * origin of the scope; and the word of an override of robots.txt, <code>robots allow "/data/"</code>.
     */
    public static final String ROBOTS = "robots";

    /**
     * The word of the links a crawl follows: <code>follow links in css 'main' to depth 2</code>.
     */
    public static final String FOLLOW = "follow";

    /**
     * The word of the kinds of document a crawl stores: <code>keep html, pdf</code>.
     */
    public static final String KEEP = "keep";

    /**
     * The word of the most entries of a crawl: <code>pages at most 5000</code>.
     */
    public static final String PAGES = "pages";

    /**
     * The word of how long a recrawl leaves an unchanged entry of a sitemap alone: <code>revisit after 7 days</code>.
     */
    public static final String REVISIT = "revisit";

    /**
     * The group of the words a crawl has one of at least: where its URLs come from besides its own.
     */
    public static final String URL_SOURCE = "source of URLs";

    // the codes of crawl, as data-collector-core names them: this module depends on nothing but the JDK
    private static final String NOT_ALONE = "crawl.not-alone";
    private static final String NOT_A_PREFIX = "crawl.not-a-prefix";
    private static final String OUT_OF_SCOPE = "crawl.out-of-scope";
    private static final String UNKNOWN_KIND = "crawl.unknown-kind";
    private static final String SECRET = "crawl.secret";
    private static final String REGION_NOT_CSS = "crawl.region-not-css";
    private static final String VALUE = "value";
    private static final String A_PREFIX = "a URL prefix, which the parameters fill in; one that starts with / is"
            + " relative to the source's";

    /**
     * The feature.
     */
    public static final Feature FEATURE = feature();

    // the grammar and the printing are package-private: the module's code gets them through the core's seam
    static {
        Features.install(NAME, (parser, handles) -> {
            CrawlGrammar grammar = new CrawlGrammar(parser, (ApiGrammar) handles.get(ApiFeature.NAME));
            return new Features.Built(grammar, grammar);
        }, new CrawlPrinting());
    }

    private CrawlFeature() {
    }

    private static Feature feature() {
        List<Word> words = List.of(
                word(CRAWL, CoreFeature.SPECIFICATION, CoreFeature.FUNCTION_GROUP, 2)
                        .follows(slot("name", "the id of the function"), slot(VALUE, "the URL of the crawl's first"
                                + " entry, which the parameters fill in; one that starts with / is relative to the"
                                + " source's"), opens(CRAWL))
                        .means("A function that crawls a web site: it starts at its URL, takes the URLs of the"
                                + " sitemaps it names and of the links it follows, fetches each document of its scope"
                                + " once, and stores the kinds it keeps. It is the only function of its"
                                + " specification.")
                        .codes("model.duplicate-function", "check.no-source", NOT_ALONE,
                                OUT_OF_SCOPE, SECRET).build(),
                word(WITHIN, CRAWL, "scope", 2).required()
                        .follows(slot(VALUE, A_PREFIX), option(keyword(EXCEPT), repeat(slot(VALUE, "a prefix under"
                                + " it that the scope leaves out"))))
                        .means("A prefix of the scope: a URL is in the scope when its canonical form starts with the"
                                + " canonical form of a within and with none of its excepts; a plain prefix, so"
                                + " \"/docs/\" is a folder and \"/docs\" takes /docs-old too. dc fetches nothing outside"
                                + " the scope.")
                        .codes("check.no-source", NOT_A_PREFIX, SECRET).build(),
                word(SITEMAPS, CRAWL, URL_SOURCE, 3).once()
                        .follows(keyword("from"), repeat(choice(List.of(keyword(ROBOTS)), List.of(slot(VALUE,
                                "the URL of a sitemap, which the parameters fill in; one that starts with / is"
                                        + " relative to the source's")))))
                        .means("The sitemaps whose entries the crawl takes, read in the order written: robots, the"
                                + " Sitemap lines of the robots.txt of each origin of the scope, or a sitemap's URL."
                                + " dc guesses no sitemap. A sitemap of an origin outside the scope is not read.")
                        .codes("check.no-source", "model.duplicate-sitemap", OUT_OF_SCOPE, SECRET).build(),
                word(FOLLOW, CRAWL, URL_SOURCE, 3).once()
                        .follows(keyword("links"), option(keyword("in"), slot("query", "a css query whose matches"
                                + " are the regions of a page where its links are read")), keyword("to"),
                                keyword("depth"), slot("number", "the most links from the crawl's URL or a sitemap's"
                                + " entry to a page, a whole number from 1"))
                        .means("Follows the links of the HTML pages the crawl fetches: the a and area elements with"
                                + " an href, as the HTML standard has them, each resolved against the page's base and"
                                + " in canonical form; a link of a page at depth d is at depth d + 1, and is fetched"
                                + " when it is in the scope, robots.txt allows it, it is not seen and its depth is at"
                                + " most the one written. A link whose rel holds nofollow is not followed, nor any"
                                + " link of a page whose robots meta or X-Robots-Tag says nofollow; a page that says"
                                + " noindex is not stored. With in, only the links inside what the css query matches"
                                + " are read.")
                        .codes("model.out-of-range", REGION_NOT_CSS).build(),
                word(KEEP, CRAWL, "kept", 4).once().byDefault("every kind")
                        .follows(repeat(slot("name", "a kind of document: html, xml, json, text, other, pdf, docx,"
                                + " xlsx, pptx, png, jpeg, gif, webp, gzip, zip or binary")))
                        .means("The kinds of document the crawl stores, each told by its Content-Type, then by its"
                                + " first bytes, never by its URL; a document of another kind is fetched and not"
                                + " stored.")
                        .codes(UNKNOWN_KIND, "model.duplicate-kind").build(),
                word(PAGES, CRAWL, "bound", 5).once().byDefault("the most the operator sets")
                        .follows(keyword("at"), keyword("most"), slot("number", "the most entries, a whole number from"
                                + " 1"))
                        .means("The most entries the crawl fetches; it ends when it has as many. Above the most the"
                                + " operator sets, the run fails at its start.")
                        .codes("model.out-of-range").build(),
                word(REVISIT, CRAWL, "recrawls", 6).once().byDefault("every entry is asked")
                        .follows(keyword("after"), slot("number", "the days, a whole number from 1"),
                                keyword("days"))
                        .means("How long a recrawl, a run told an earlier crawl's topic to compare with, takes an"
                                + " entry for unchanged without asking for it: one whose sitemap gives the lastmod it"
                                + " gave then, and that was last asked for fewer than this many days before the"
                                + " recrawl started. An entry without a lastmod is asked for all the same.")
                        .codes("model.out-of-range").build(),
                word(ROBOTS, CRAWL, ROBOTS, 7)
                        .follows(keyword("allow"), slot(VALUE, A_PREFIX))
                        .means("Overrides robots for a URL under the prefix, on a host the operator lists for it"
                                + " (data.collector.crawl.robots-override-hosts): the URL is fetched although the"
                                + " robots.txt of its origin disallows it, and a page's noindex and nofollow do not"
                                + " hold. A prefix that is an origin's root bypasses that origin's robots.txt: one that"
                                + " cannot be read does not fail the run, and the sitemaps the crawl names are read"
                                + " whatever it says. It never lifts a crawl-delay of a robots.txt that can be read, or"
                                + " a limit. For one's own services.")
                        .codes("check.no-source", OUT_OF_SCOPE, NOT_A_PREFIX, SECRET)
                        .build());
        return new Feature(NAME, VERSION, Feature.Kind.DOMAIN, "Crawling a web site",
                "Crawling a web site: a function that starts at a URL, the sitemaps it names and the links it follows,"
                        + " keeps to a declared scope, obeys robots.txt, and stores the documents of the kinds it"
                        + " keeps.",
                List.of(ApiFeature.NAME), null, List.of(block()), List.of(), words, takes(), List.of(),
                List.of(), List.of(), List.of(), codes());
    }

    // api's fetch in the block of a crawl: the fetcher of its HTML pages
    private static List<Feature.Taken> takes() {
        return List.of(new Feature.Taken(ApiFeature.NAME, ApiFeature.fetchWith(CRAWL, "fetcher", 1)
                .means("The fetcher the crawl's HTML pages are fetched through, with its options, in place of http,"
                        + " dc's own: each entry is asked first with a HEAD through http, and an answer of HTML, or a"
                        + " 405 or 501, is fetched again through the fetcher, while any other answer is fetched"
                        + " through http, as is robots.txt and every sitemap. The fetcher is given the entry's URL"
                        + " and the headers dc adds, never the source's, and follows no redirect: dc follows each one"
                        + " under the scope and robots.txt. A crawl through another fetcher has no login.")
                .codes("fetch.unknown", "fetch.credentials", "model.duplicate-argument").build()));
    }

    private static Block block() {
        return new Block(CRAWL, "the crawl", "The login of a crawl, the fetcher of its HTML pages, its scope, where its"
                + " URLs come from besides its own (its sitemaps, the links it follows, or both), the kinds it keeps,"
                + " its bound, when a recrawl asks again, and where it overrides robots.txt.", List.of("the login", "the fetcher",
                "the scope", "where URLs come from", "what is kept", "the bound", "recrawls", "robots"), URL_SOURCE,
                List.of());
    }

    private static List<DiagnosticCode> codes() {
        return List.of(
                new DiagnosticCode("model.duplicate-function", "Two functions with the same id."),
                new DiagnosticCode("model.duplicate-kind", "A kind written twice in keep."),
                new DiagnosticCode("model.duplicate-sitemap", "A source written twice in sitemaps from: robots, or"
                        + " a sitemap's URL written in full whose canonical form is that of one before it."),
                new DiagnosticCode("model.out-of-range", "A pages at most, a depth of follow links, or the days of a"
                        + " revisit after, below 1."),
                new DiagnosticCode("check.no-source", "A URL or a prefix written with / first in a specification"
                        + " without a source."),
                new DiagnosticCode(NOT_ALONE, "A crawl beside another function: a crawl is the only"
                        + " function of its specification, but for a browser journey, its start, with no steps on"
                        + " its page, that gives the crawl's login its session."),
                new DiagnosticCode(NOT_A_PREFIX, "A within, an except or a robots allow, written in full,"
                        + " that is not an absolute http or https URL with a host, without user information and"
                        + " without a fragment; or an except that does not start with its within."),
                new DiagnosticCode(OUT_OF_SCOPE, "The crawl's URL, a sitemap's URL (its origin) or a"
                        + " robots allow, written in full, outside the scope."),
                new DiagnosticCode(REGION_NOT_CSS, "A follow links in whose query is not one query of css: the"
                        + " regions of a page are read as HTML."),
                new DiagnosticCode(UNKNOWN_KIND, "A kind in keep that is not a kind of document dc"
                        + " tells."),
                new DiagnosticCode(SECRET, "A value of a crawl that reads a secret, a setting or a call,"
                        + " directly, through a parameter or through the source's URL: a crawl's URLs are written to"
                        + " the stream."));
    }
}
