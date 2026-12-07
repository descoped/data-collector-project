package io.descoped.dc.core.compile;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.TextModels;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.DryRunRefusedException;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.dsl.language.SpecCodes;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The checks of a crawl, each code from a text: what the check of the specification reports, by code, address and
 * field. A crawl that passes them is refused only because dc does not run one yet, by a worker and by a dry run.
 */
class CrawlChecksTest {

    // the example of the language, without follow, which C7 adds
    static final String SITE = """
            specification SITE "Example site" {
              uses api 1, crawl 1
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

              crawl site "/" {
                within "/" except "/logg-inn", "/sok"
                within "https://filer.example.no/"
                sitemaps from robots, "/sitemap-extra.xml"
                keep html, pdf, docx, xlsx
                pages at most 5000
                robots allow "/data/"
              }
            }
            """;

    private static List<String> found(String text) {
        return SpecificationCheck.of(TextModels.read(text)).diagnostics().stream()
                .map(diagnostic -> diagnostic.code() + " " + diagnostic.address() + " " + diagnostic.field())
                .toList();
    }

    // a crawl of a source, its lines in the block
    private static String crawl(String lines) {
        return crawl("\"https://www.example.no\"", lines);
    }

    private static String crawl(String source, String lines) {
        return """
                specification S "s" {
                  uses api 1, crawl 1
                  topic "t"
                  parameter host = "www.example.no"
                  parameter token = setting 'site.token'
                  parameter through = "${token}"
                  source %s
                  crawl site "/" {
                %s
                  }
                }
                """.formatted(source, lines.indent(4).stripTrailing());
    }

    @Test
    void theExampleChecksCleanAndIsRefusedOnlyBecauseNoCrawlRunsYet() {
        assertEquals(List.of(LimitCodes.CRAWL_NOT_BUILT + " site null"), found(SITE));
        assertEquals(List.of(), CrawlChecks.check(TextModels.read(SITE)));
    }

    @Test
    void aCrawlIsTheOnlyFunction() {
        // the get is not reached from the crawl, the start, either
        assertEquals(List.of("check.unreachable-function page null", CrawlCodes.NOT_ALONE + " site null"), found("""
                specification S "s" {
                  uses api 1, crawl 1
                  topic "t"
                  crawl site "https://example.org/" {
                    within "https://example.org/"
                    sitemaps from robots
                  }
                  get page "https://example.org/page" {
                    store page
                  }
                }
                """));
    }

    @Test
    void aWithinAnExceptAndARobotsAllowArePrefixesOfUrls() {
        assertEquals(List.of(
                        CrawlCodes.NOT_A_PREFIX + " site:within[0]:except[0] null",
                        CrawlCodes.NOT_A_PREFIX + " site:within[0]:except[1] null",
                        CrawlCodes.NOT_A_PREFIX + " site:within[1] prefix",
                        CrawlCodes.NOT_A_PREFIX + " site:within[2] prefix",
                        CrawlCodes.NOT_A_PREFIX + " site:within[3] prefix",
                        CrawlCodes.NOT_A_PREFIX + " site:robotsAllow[0] null"),
                found(crawl("""
                        within "/" except "https://other.example.no/", "/a#b"
                        within "ftp://www.example.no/"
                        within "https://user@www.example.no/"
                        within "https://www.example.no/#top"
                        sitemaps from robots
                        robots allow "mailto:me@example.no\"""")));
    }

    @Test
    void theUrlTheSitemapsAndTheRobotsAllowsAreInTheScope() {
        assertEquals(List.of(
                        CrawlCodes.OUT_OF_SCOPE + " site url",
                        CrawlCodes.OUT_OF_SCOPE + " site:sitemaps[2] null",
                        CrawlCodes.OUT_OF_SCOPE + " site:sitemaps[3] null",
                        CrawlCodes.OUT_OF_SCOPE + " site:robotsAllow[0] null",
                        CrawlCodes.OUT_OF_SCOPE + " site:robotsAllow[1] null"),
                found(crawl("""
                        within "/docs/" except "/docs/private/"
                        sitemaps from robots, "/sitemap.xml", "https://other.example.no/sitemap.xml", "ftp://x/s.xml"
                        robots allow "/docs/private/data/"
                        robots allow "https://other.example.no/"
                        robots allow "/docs/data/"
                        robots allow "/\"""")));
    }

    @Test
    void aSitemapWrittenTwoWaysIsOneSitemap() {
        assertEquals(List.of(CrawlCodes.DUPLICATE_SITEMAP + " site:sitemaps[2] null",
                        CrawlCodes.DUPLICATE_SITEMAP + " site:sitemaps[3] null"),
                found(crawl("""
                        within "/"
                        sitemaps from "/sitemap.xml", "/other.xml", "HTTPS://www.example.no:443/sitemap.xml", \
                        "https://www.example.no/a/../other.xml#x\"""")));
    }

    @Test
    void aValueAParameterFillsIsCheckedWhenTheRunStarts() {
        assertEquals(List.of(LimitCodes.CRAWL_NOT_BUILT + " site null"), found(crawl("""
                within "https://${host}/"
                sitemaps from "https://other.example.no/sitemap.xml"
                robots allow "https://${host}/elsewhere/\"""")));
    }

    @Test
    void aKindDcDoesNotTellIsRefused() {
        assertEquals(List.of(CrawlCodes.UNKNOWN_KIND + " site:keep[1] null",
                        CrawlCodes.UNKNOWN_KIND + " site:keep[2] null"),
                found(crawl("""
                        within "/"
                        sitemaps from robots
                        keep html, word, Pdf, zip""")));
    }

    @Test
    void aCrawlReadsNoSecretSettingOrCall() {
        assertEquals(List.of(
                        CrawlCodes.SECRET + " site:within[0] prefix",
                        CrawlCodes.SECRET + " site:within[0]:except[0] null",
                        CrawlCodes.SECRET + " site:sitemaps[1] null",
                        CrawlCodes.SECRET + " site:robotsAllow[0] null"),
                found(crawl("""
                        within "/${through}" except setting 'site.except'
                        sitemaps from robots, secret 'sitemap'
                        robots allow "/${token}\"""")));
        assertEquals(List.of(
                        CrawlCodes.SECRET + " site url",
                        CrawlCodes.SECRET + " site:within[0] prefix",
                        CrawlCodes.SECRET + " site:sitemaps[0] null"),
                found(crawl("setting 'source'", """
                        within "/"
                        sitemaps from "/sitemap.xml"
                        robots allow "https://www.example.no/\"""")));
    }

    @Test
    void aCrawlNamesItsFeature() {
        Specification model = TextModels.read(SITE.replace("sitemaps from robots, \"/sitemap-extra.xml\"", "sitemaps from \"/sitemap-extra.xml\""));
        assertEquals(List.of(LimitCodes.CRAWL_NOT_BUILT), SpecificationCheck.of(model).diagnostics().stream()
                .map(Diagnostic::code).toList(), "sitemaps without robots");
        Map<String, io.descoped.dc.api.model.FeatureVersion> uses = new java.util.LinkedHashMap<>(model.uses());
        uses.remove("crawl");
        Specification without = new Specification(model.id(), model.name(), uses, model.topic(), model.parameters(),
                model.source(), model.logins(), model.functions(), model.start());
        assertEquals(List.of(SpecCodes.NOT_IN_USES), SpecificationCheck.of(without).diagnostics().stream()
                .map(Diagnostic::code).toList());
    }

    @Test
    void aWorkerAndADryRunRefuseACrawl() {
        Specification model = TextModels.read(SITE);
        PlanException refused = assertThrows(PlanException.class, () -> Worker.newBuilder().specification(model)
                .configuration(Map.of()).build());
        assertEquals(List.of(LimitCodes.CRAWL_NOT_BUILT), refused.diagnostics().stream().map(Diagnostic::code)
                .toList());
        DryRun.SavedResponse response = new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("text/html")),
                "<html></html>".getBytes(StandardCharsets.UTF_8));
        DryRunRefusedException crawl = assertThrows(DryRunRefusedException.class, () -> DryRun.run(model, "site",
                response, Map.of(), Map.of(), Map.of()));
        assertTrue(crawl.getMessage().contains("is a crawl"), crawl::getMessage);
        assertFalse(crawl.getMessage().contains("example.no"), crawl::getMessage);
    }
}
