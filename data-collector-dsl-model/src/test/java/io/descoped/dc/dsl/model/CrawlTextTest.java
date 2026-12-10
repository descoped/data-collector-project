package io.descoped.dc.dsl.model;

import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.api.model.FunctionArgument;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.SpecificationDump;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.api.Fetch;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.crawl.Crawl;
import io.descoped.dc.api.model.crawl.FollowLinks;
import io.descoped.dc.api.model.crawl.RobotsSitemaps;
import io.descoped.dc.api.model.crawl.SitemapUrl;
import io.descoped.dc.api.model.crawl.Within;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.ModelCheckCodes;
import io.descoped.dc.api.plan.ModelChecks;
import io.descoped.dc.api.plan.StepAddress;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A crawl as a text writes it: every line of its block is read into the model with its place, the model prints back
 * to the same text and reads back as itself, and what the model cannot hold, or the text cannot say, is reported.
 */
class CrawlTextTest {

    private static final String SITE = """
            specification SITE "Example site" {
              uses api 1, crawl 1, auth 1, css 1
              topic "example-site-${run}"
              parameter run = "2026-12-07"
              source "https://www.example.no" {
                limits {
                  at most 2 at once
                  blocked when body under 2 KB
                }
                limits for "https://filer.example.no" {
                  at most 1 at once
                }
              }
              auth login {
                post "/token" {
                  next token = body
                }
                header Authorization = "Bearer ${token}"
              }

              crawl site "/" {
                auth login
                within "/" except "/logg-inn", "/sok"
                within "https://filer.example.no/"
                sitemaps from robots, "/sitemap-extra.xml"
                follow links in css 'main' to depth 2
                keep html, pdf, docx, xlsx
                pages at most 5000
                revisit after 7 days
                robots allow "/data/"
              }
            }
            """;

    private static ReadResult read(String text) {
        return Texts.valid(text);
    }

    @Test
    void everyLineIsReadIntoTheModel() {
        Specification model = read(SITE).specification();
        Crawl crawl = (Crawl) model.functions().get("site");
        assertEquals("site", model.start());
        assertEquals(new Template("/"), crawl.url());
        assertEquals("login", crawl.login());
        assertEquals(List.of(new Within(new Template("/"), List.of(new Template("/logg-inn"), new Template("/sok"))),
                new Within(new Template("https://filer.example.no/"), List.of())), crawl.within());
        assertEquals(List.of(new RobotsSitemaps(), new SitemapUrl(new Template("/sitemap-extra.xml"))),
                crawl.sitemaps());
        assertEquals(new FollowLinks(2, new LanguageQuery("css", "main", null, Map.of())), crawl.follow());
        assertEquals(List.of("html", "pdf", "docx", "xlsx"), crawl.keep());
        assertEquals(5000L, crawl.pages());
        assertEquals(7L, crawl.revisit());
        assertEquals(List.of(new Template("/data/")), crawl.robotsAllow());
        assertEquals(List.of(), ModelChecks.check(model), "the crawl fits the model's checks");
    }

    @Test
    void aCrawlWithoutKeepOrPagesKeepsEveryKindUpToTheOperatorsMost() {
        Crawl crawl = (Crawl) read("""
                specification S "s" {
                  uses api 1, crawl 1
                  topic "t"
                  crawl site "https://example.org/" {
                    within "https://example.org/"
                    sitemaps from "https://example.org/sitemap.xml"
                  }
                }
                """).specification().functions().get("site");
        assertEquals(List.of(), crawl.keep());
        assertNull(crawl.pages());
        assertNull(crawl.login());
        assertNull(crawl.follow());
        assertEquals(List.of(new SitemapUrl(new Template("https://example.org/sitemap.xml"))), crawl.sitemaps());
    }

    @Test
    void theModelPrintsAsTheTextAndReadsBackAsItself() {
        Specification model = read(SITE).specification();
        PrintResult printed = SpecificationPrinter.print(model);
        assertEquals(List.of(), printed.diagnostics());
        assertEquals(SITE, printed.text());
        assertEquals(SpecificationDump.dump(model), SpecificationDump.dump(read(printed.text()).specification()));
    }

    @Test
    void everyPartHasItsPlace() {
        ReadResult result = read(SITE);
        SourceMap map = result.sourceMap();
        StepAddress site = StepAddress.of("site");
        assertEquals("crawl site \"/\" {", firstLine(at(SITE, map.find(site))));
        assertEquals("\"/\"", at(SITE, map.find(site.part("url"))));
        assertEquals("login", at(SITE, map.find(site.part("login"))));
        assertEquals("within \"https://filer.example.no/\"", at(SITE, map.find(site.part("within").index(1))));
        assertEquals("\"/\"", at(SITE, map.find(site.part("within").index(0).part("prefix"))));
        assertEquals("\"/sok\"", at(SITE, map.find(site.part("within").index(0).part("except").index(1))));
        assertEquals("sitemaps from robots, \"/sitemap-extra.xml\"", at(SITE, map.find(site.part("sitemaps"))));
        assertEquals("robots", at(SITE, map.find(site.part("sitemaps").index(0))));
        assertEquals("\"/sitemap-extra.xml\"", at(SITE, map.find(site.part("sitemaps").index(1))));
        assertEquals("follow links in css 'main' to depth 2", at(SITE, map.find(site.part("follow"))));
        assertEquals("2", at(SITE, map.find(site.part("follow").part("depth"))));
        assertEquals("css 'main'", at(SITE, map.find(site.part("follow").part("region"))));
        assertEquals("'main'", at(SITE, map.find(site.part("follow").part("region").part("text"))));
        assertEquals("pdf", at(SITE, map.find(site.part("keep").index(1))));
        assertEquals("5000", at(SITE, map.find(site.part("pages"))));
        assertEquals("\"/data/\"", at(SITE, map.find(site.part("robotsAllow").index(0))));
        assertEquals("site:within[1]", site.part("within").index(1).toString());
    }

    // a crawl may follow links and name no sitemap; the region is any query to the text, and dc's compile says it
    // must be one of css
    @Test
    void aCrawlThatFollowsLinksOnlyPrintsAndReadsBack() {
        String text = """
                specification S "s" {
                  uses api 1, crawl 1, jq 1
                  topic "t"

                  crawl site "https://example.org/" {
                    within "https://example.org/"
                    follow links in jq '.a' to depth 1
                  }
                }
                """;
        Specification model = read(text).specification();
        Crawl crawl = (Crawl) model.functions().get("site");
        assertEquals(List.of(), crawl.sitemaps());
        assertEquals(1, crawl.follow().depth());
        PrintResult printed = SpecificationPrinter.print(model);
        assertEquals(List.of(), printed.diagnostics());
        assertEquals(text, printed.text());
    }

    // the fetcher of a crawl's HTML pages is api's fetch with, which the crawl's block takes; it stands after the login
    // and reads into the model, prints back, and has its place
    @Test
    void theFetcherOfACrawlReadsPrintsAndHasItsPlace() {
        String text = """
                specification S "s" {
                  uses api 1, crawl 1, browser 1
                  topic "t"

                  crawl site "https://example.org/" {
                    fetch with browser(wait = 'networkidle', selector = 'main a')
                    within "https://example.org/"
                    follow links to depth 1
                  }
                }
                """;
        ReadResult result = read(text);
        Crawl crawl = (Crawl) result.specification().functions().get("site");
        assertEquals(new Fetch("browser", ordered("wait", "networkidle", "selector", "main a")), crawl.fetch());
        StepAddress site = StepAddress.of("site");
        assertEquals("fetch with browser(wait = 'networkidle', selector = 'main a')",
                at(text, result.sourceMap().find(site.part("fetch"))));
        assertEquals("selector = 'main a'", at(text, result.sourceMap().find(site.part("fetch").part("options")
                .key("selector"))));
        PrintResult printed = SpecificationPrinter.print(result.specification());
        assertEquals(List.of(), printed.diagnostics());
        assertEquals(text, printed.text());
    }

    private static Map<String, FunctionArgument> ordered(String first, String firstValue, String second,
                                                         String secondValue) {
        Map<String, FunctionArgument> options = new LinkedHashMap<>();
        options.put(first, new Template(firstValue));
        options.put(second, new Template(secondValue));
        return options;
    }

    @Test
    void aDepthBelowOneIsReported() {
        String text = """
                specification S "s" {
                  uses api 1, crawl 1
                  topic "t"
                  crawl site "https://example.org/" {
                    within "https://example.org/"
                    follow links to depth 0
                  }
                }
                """;
        List<Diagnostic> diagnostics = SpecificationReader.read("t.dc", text).diagnostics();
        assertEquals(List.of(ModelCodes.OUT_OF_RANGE + " 6:27"), diagnostics.stream().map(diagnostic ->
                diagnostic.code() + " " + diagnostic.origin().line() + ":" + diagnostic.origin().column()).toList());
    }

    @Test
    void aKindTwiceAndAMostBelowOneAreReported() {
        String text = """
                specification S "s" {
                  uses api 1, crawl 1
                  topic "t"
                  crawl site "https://example.org/" {
                    within "https://example.org/"
                    sitemaps from robots
                    keep html, pdf, html
                    pages at most 0
                    revisit after 0 days
                  }
                }
                """;
        List<Diagnostic> diagnostics = SpecificationReader.read("t.dc", text).diagnostics();
        assertEquals(List.of(ModelCodes.DUPLICATE_KIND + " 7:21", ModelCodes.OUT_OF_RANGE + " 8:19",
                ModelCodes.OUT_OF_RANGE + " 9:19"),
                diagnostics.stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.origin().line() + ":"
                        + diagnostic.origin().column()).toList());
    }

    @Test
    void anUnknownLoginAndASlashWithoutASourceAreFoundByTheModelsChecks() {
        Specification model = read("""
                specification S "s" {
                  uses api 1, crawl 1, auth 1
                  topic "t"
                  crawl site "/" {
                    auth nobody
                    within "/"
                    sitemaps from robots, "/sitemap.xml"
                    robots allow "/data/"
                  }
                }
                """).specification();
        // by address, as the checks give them
        assertEquals(List.of(ModelCheckCodes.NO_SOURCE + " site url", ModelCheckCodes.UNKNOWN_AUTH + " site login",
                        ModelCheckCodes.NO_SOURCE + " site:robotsAllow[0] null",
                        ModelCheckCodes.NO_SOURCE + " site:sitemaps[1] null",
                        ModelCheckCodes.NO_SOURCE + " site:within[0] prefix"),
                ModelChecks.check(model).stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.address()
                        + " " + diagnostic.field()).toList());
    }

    @Test
    void aCrawlTheTextCannotSayIsReported() {
        Crawl crawl = new Crawl("site", new Template("https://example.org/"), null, null,
                List.of(new Within(new Template("https://example.org/"), List.of())), List.of(new RobotsSitemaps()),
                null, List.of("html page"), null, null, List.of());
        Map<String, FeatureVersion> uses = new LinkedHashMap<>();
        uses.put("api", new FeatureVersion(1, 0));
        Specification model = new Specification("S", "s", uses, new Template("t"), Map.of(), null, List.of(),
                Map.of("site", crawl), "site");
        PrintResult printed = SpecificationPrinter.print(model);
        assertEquals(List.of(PrintCodes.NOT_A_NAME + " site:keep", PrintCodes.NOT_IN_USES + " site"),
                printed.diagnostics().stream().map(diagnostic -> diagnostic.code() + " " + diagnostic.address())
                        .toList());
    }

    private static String at(String text, Optional<SourcePlace> place) {
        assertTrue(place.isPresent());
        return text.substring(place.get().start(), place.get().end());
    }

    private static String firstLine(String text) {
        return text.lines().findFirst().orElseThrow();
    }
}
