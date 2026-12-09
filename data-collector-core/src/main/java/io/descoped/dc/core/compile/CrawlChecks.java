package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Crawl;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.LanguageQuery;
import io.descoped.dc.api.model.SitemapUrl;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.Within;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.StepAddress;
import io.descoped.dc.core.crawl.CanonicalUrl;
import io.descoped.dc.core.crawl.Scope;
import io.descoped.dc.core.document.DocumentKind;
import io.descoped.dc.core.value.Values;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The checks of a crawl ({@link CrawlCodes}), beside the checks on the model: a crawl is the only function of its
 * specification, its values read no secret, setting or call, its {@code within} and {@code except} lines are prefixes
 * of URLs, its URL, its sitemaps and its {@code robots allow} lines are in its scope, no two of its sitemaps are one
 * canonical URL, the region of the links it follows is a query of css, and it keeps kinds dc tells. A value is checked against the scope when the text writes it whole, and against the scope only when every
 * {@code within} and {@code except} is written whole: a value a parameter fills is checked when the run starts.
 */
final class CrawlChecks {

    private static final String PREFIX = "prefix";
    private static final String CSS = "css";
    private static final Set<String> KINDS = Arrays.stream(DocumentKind.values()).map(DocumentKind::label)
            .collect(Collectors.toUnmodifiableSet());

    private final Specification model;
    private final List<Diagnostic> diagnostics = new ArrayList<>();

    private CrawlChecks(Specification model) {
        this.model = model;
    }

    /**
     * Checks the crawls of a model.
     *
     * @param model the model
     * @return the errors, crawl by crawl in the order of its lines; empty when the model has no crawl
     */
    static List<Diagnostic> check(Specification model) {
        CrawlChecks checks = new CrawlChecks(model);
        for (Function function : model.functions().values()) {
            if (function instanceof Crawl crawl) {
                checks.crawl(crawl);
            }
        }
        return List.copyOf(checks.diagnostics);
    }

    private void crawl(Crawl crawl) {
        StepAddress at = StepAddress.of(crawl.id());
        String of = " of the crawl " + crawl.id();
        if (model.functions().size() > 1) {
            error(CrawlCodes.NOT_ALONE, at, null, "The crawl " + crawl.id() + " is not the only function of its"
                    + " specification: a crawl owns the order of its topic, so a specification with a crawl has no"
                    + " other function");
        }
        secret(crawl.url(), at, "url", "the URL" + of);
        Scope scope = scope(crawl, at, of);
        String url = url(crawl.url());
        if (url != null) {
            String canonical = CanonicalUrl.of(url);
            if (canonical == null || scope != null && !scope.contains(canonical)) {
                error(CrawlCodes.OUT_OF_SCOPE, at, "url", "The URL" + of + " is "
                        + (canonical == null ? "no http or https URL a crawl can fetch" : "not in its scope"));
            }
        }
        sitemaps(crawl, at, of, scope);
        if (crawl.follow() != null && crawl.follow().region() != null
                && !(crawl.follow().region() instanceof LanguageQuery(var language, _, var input, var bindings)
                && CSS.equals(language) && input == null && bindings.isEmpty())) {
            error(CrawlCodes.REGION_NOT_CSS, at.part("follow"), "region", "The region of the links" + of + " is"
                    + " not one query of css: a page's regions are read as HTML, by a css query alone");
        }
        robots(crawl, at, of, scope);
        kinds(crawl, at);
    }

    // the scope the within lines write; null when one of them is not written whole, or is no prefix
    private Scope scope(Crawl crawl, StepAddress at, String of) {
        List<Scope.Line> lines = new ArrayList<>();
        boolean known = true;
        for (int i = 0; i < crawl.within().size(); i++) {
            Within within = crawl.within().get(i);
            StepAddress line = at.part("within").index(i);
            secret(within.prefix(), line, PREFIX, "a within" + of);
            String prefix = prefix(within.prefix(), line, PREFIX, "the within " + (i + 1) + of);
            List<String> except = new ArrayList<>();
            known &= excepts(within, line, prefix, i, of, except);
            known &= prefix != null;
            if (prefix != null) {
                lines.add(new Scope.Line(prefix, except));
            }
        }
        return known ? new Scope(lines) : null;
    }

    // adds the canonical excepts of a within to except; false when one of them is not known
    private boolean excepts(Within within, StepAddress line, String prefix, int i, String of, List<String> except) {
        boolean known = true;
        for (int j = 0; j < within.except().size(); j++) {
            StepAddress place = line.part("except").index(j);
            secret(within.except().get(j), place, null, "an except" + of);
            String excepted = prefix(within.except().get(j), place, null, "the except " + (j + 1)
                    + " of the within " + (i + 1) + of);
            if (excepted != null && prefix != null && !excepted.startsWith(prefix)) {
                error(CrawlCodes.NOT_A_PREFIX, place, null, "The except " + (j + 1) + " of the within "
                        + (i + 1) + of + " does not start with the within's prefix: an except leaves out a part"
                        + " of its within");
            }
            if (excepted == null) {
                known = false;
            } else {
                except.add(excepted);
            }
        }
        return known;
    }

    private void kinds(Crawl crawl, StepAddress at) {
        for (int k = 0; k < crawl.keep().size(); k++) {
            String kind = crawl.keep().get(k);
            if (!KINDS.contains(kind)) {
                error(CrawlCodes.UNKNOWN_KIND, at.part("keep").index(k), null, "The kind " + kind + " is not a kind"
                        + " of document dc tells: " + String.join(", ", Arrays.stream(DocumentKind.values())
                        .map(DocumentKind::label).toList()));
            }
        }
    }

    private void sitemaps(Crawl crawl, StepAddress at, String of, Scope scope) {
        Map<String, Integer> seen = new HashMap<>();
        for (int k = 0; k < crawl.sitemaps().size(); k++) {
            if (crawl.sitemaps().get(k) instanceof SitemapUrl(var value)) {
                sitemap(value, at.part("sitemaps").index(k), k, of, scope, seen);
            }
        }
    }

    private void sitemap(Value value, StepAddress place, int k, String of, Scope scope, Map<String, Integer> seen) {
        secret(value, place, null, "a sitemap" + of);
        String url = url(value);
        if (url != null) {
            String canonical = CanonicalUrl.of(url);
            Integer first = canonical == null ? null : seen.putIfAbsent(canonical, k);
            if (first != null) {
                error(CrawlCodes.DUPLICATE_SITEMAP, place, null, "The sitemap " + (k + 1) + of + " is the sitemap "
                        + (first + 1) + " written another way: each is read once");
            } else if (canonical == null) {
                error(CrawlCodes.OUT_OF_SCOPE, place, null, "The sitemap " + (k + 1) + of + " is no http or"
                        + " https URL a crawl can read");
            } else if (scope != null && !scope.origins().contains(CanonicalUrl.origin(canonical))) {
                error(CrawlCodes.OUT_OF_SCOPE, place, null, "The sitemap " + (k + 1) + of + " is of the origin "
                        + CanonicalUrl.origin(canonical) + ", which is none of the scope's: "
                        + String.join(", ", scope.origins()));
            }
        }
    }

    private void robots(Crawl crawl, StepAddress at, String of, Scope scope) {
        for (int i = 0; i < crawl.robotsAllow().size(); i++) {
            StepAddress place = at.part("robotsAllow").index(i);
            secret(crawl.robotsAllow().get(i), place, null, "a robots allow" + of);
            String prefix = prefix(crawl.robotsAllow().get(i), place, null, "the robots allow " + (i + 1) + of);
            if (prefix != null && scope != null && !scope.overlaps(prefix)) {
                error(CrawlCodes.OUT_OF_SCOPE, place, null, "The robots allow " + (i + 1) + of + " reaches nothing"
                        + " of the scope: it overrides robots only where the crawl fetches");
            }
        }
    }

    // the canonical form of a prefix the text writes whole; null when it does not, or when it is no prefix, which is
    // reported
    private String prefix(Value value, StepAddress at, String field, String the) {
        String url = url(value);
        if (url == null) {
            return null;
        }
        String canonical = url.indexOf('#') >= 0 ? null : CanonicalUrl.of(url);
        if (canonical == null) {
            error(CrawlCodes.NOT_A_PREFIX, at, field, "The prefix of " + the + " is not an absolute http or https"
                    + " URL with a host, without user information and without a fragment");
        }
        return canonical;
    }

    // the URL a value names when the text writes it whole: with the source's URL first when it starts with /
    private String url(Value value) {
        String text = whole(value);
        if (text == null || !text.startsWith("/")) {
            return text;
        }
        String source = model.source() == null ? null : whole(model.source().url());
        return source == null ? null : source + text;
    }

    private static String whole(Value value) {
        if (!(value instanceof Template template) || template.hasPlaceholders()) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        for (Template.Part part : template.parts()) {
            if (part instanceof Template.Plain(var plain)) {
                text.append(plain);
            }
        }
        return text.toString();
    }

    // a crawl writes its URLs to the stream: none reads a secret, a setting or a call
    private void secret(Value value, StepAddress at, String field, String what) {
        if (readsHidden(model, value)) {
            error(CrawlCodes.SECRET, at, field, "The value of " + what + " reads a secret, a setting or a call,"
                    + " directly, through a parameter or through the source's URL: a crawl writes its URLs to the"
                    + " stream, so they read none");
        }
    }

    /**
     * Whether a value reads a secret, a setting or a call: directly, through a parameter, or, when it starts with
     * {@code /}, through the source's URL. A crawl and a journey give their URLs to where no secret goes.
     *
     * @param model the model, whose parameters and source the value may read
     * @param value the value
     * @return {@code true} when it reads one
     */
    static boolean readsHidden(Specification model, Value value) {
        if (reads(model, value, new HashSet<>())) {
            return true;
        }
        return value instanceof Template(var text) && text.startsWith("/") && model.source() != null
                && reads(model, model.source().url(), new HashSet<>());
    }

    private static boolean reads(Specification model, Value value, Set<String> seen) {
        if (Values.readsSecret(value) || Values.readsSetting(value) || !Values.calls(value).isEmpty()) {
            return true;
        }
        for (String name : Values.names(value)) {
            Value parameter = model.parameters().get(name);
            if (parameter != null && seen.add(name) && reads(model, parameter, seen)) {
                return true;
            }
        }
        return false;
    }

    private void error(String code, StepAddress address, String field, String message) {
        diagnostics.add(Diagnostic.error(code, address, field, message));
    }
}
