package io.descoped.dc.core.compile;

import java.util.List;

/**
 * The codes of the checks of a crawl ({@code CrawlChecks}): what a crawl cannot be, found before it runs. Each names
 * the kind of finding; the diagnostic's address and field say where it is. A value is checked when the text writes it
 * whole: without a name or a call in it, and, when it starts with {@code /}, with the source's URL written whole too.
 */
public final class CrawlCodes {

    /**
     * A crawl beside another function: a crawl owns the order of its topic and of its pages, so it is the only
     * function of its specification, but for a browser journey, its start, with no steps on its page, that gives the
     * crawl's login its session ({@code auth name from journey}).
     */
    public static final String NOT_ALONE = "crawl.not-alone";

    /**
     * A {@code within}, an {@code except} or a {@code robots allow} that is not an absolute {@code http} or
     * {@code https} URL with a host, without user information and without a fragment; or an {@code except} that does
     * not start with the prefix of its {@code within}.
     */
    public static final String NOT_A_PREFIX = "crawl.not-a-prefix";

    /**
     * The crawl's URL is not in its scope, a sitemap's URL is of an origin that is none of the scope's, or a
     * {@code robots allow} reaches nothing of the scope.
     */
    public static final String OUT_OF_SCOPE = "crawl.out-of-scope";

    /**
     * A kind in {@code keep} that is not a kind of document dc tells.
     */
    public static final String UNKNOWN_KIND = "crawl.unknown-kind";

    /**
     * A value of a crawl that reads a secret, a setting or a call: directly, through a parameter, or, when it starts
     * with {@code /}, through the source's URL. A crawl writes its URLs to the stream.
     */
    public static final String SECRET = "crawl.secret";

    /**
     * A {@code follow links in} whose query is not one query of {@code css}, without an input: the regions of a page
     * are read as HTML.
     */
    public static final String REGION_NOT_CSS = "crawl.region-not-css";

    /**
     * Two sitemaps' URLs written whole whose canonical forms are the same: the code the reading of a text gives two
     * written the same way (data-collector-dsl-model's {@code ModelCodes}), which only the compile can tell for two
     * written differently.
     */
    public static final String DUPLICATE_SITEMAP = "model.duplicate-sitemap";

    /**
     * Every code of the checks of a crawl, in the order above.
     */
    public static final List<String> ALL = List.of(NOT_ALONE, NOT_A_PREFIX, OUT_OF_SCOPE, UNKNOWN_KIND, SECRET,
            REGION_NOT_CSS, DUPLICATE_SITEMAP);

    private CrawlCodes() {
    }
}
