package io.descoped.dc.core;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.crawl.CrawlEntry;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.DryRunRefusedException;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The dry run of a crawl: one entry, its URL or the argument url at the depth of the argument depth, tried against a
 * saved response, with nothing sent and nothing stored. What it gives: the record a run writes and the document it
 * stores, the outcome, the kind, the directives of the page and its links with their fates; robots.txt is not read,
 * and the result says so.
 */
class CrawlDryRunTest {

    private static final String SITE = "https://www.site.test";
    private static final Specification CRAWL = TextModels.read("""
            specification S "s" {
              uses api 1, crawl 1, css 1
              topic "site"
              source "https://www.site.test"
              crawl site "/" {
                within "/" except "/search"
                follow links in css 'main' to depth 2
                keep html
              }
            }
            """);

    private static DryRun.SavedResponse html(String html) {
        return new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("text/html; charset=utf-8")),
                html.getBytes(StandardCharsets.UTF_8));
    }

    private static DryRun.Result run(DryRun.SavedResponse response, Map<String, ?> arguments) {
        return DryRun.run(CRAWL, "site", response, Map.of(), arguments, Map.of());
    }

    private static List<String> fates(DryRun.Result result) {
        return result.crawl().listed().stream().map(link -> (link.url() == null ? "" : link.url().replace(SITE, "")
                + " ") + link.fate()).toList();
    }

    private static final String PAGE = """
            <html><head><title>start</title></head><body>
            <nav><a href="/menu">menu</a></nav>
            <main><a href="/a">a</a> <a href="/a">a again</a> <a href="/">home</a>
            <a href="https://elsewhere.test/x">out</a> <a href="/search/q">search</a>
            <a href="javascript:void(0)">script</a> <a rel="nofollow" href="/b">b</a></main>
            </body></html>""";

    @Test
    void theCrawlsUrlIsTriedAndItsLinksGetTheirFates() {
        DryRun.Result result = run(html(PAGE), Map.of());
        assertNull(result.failure(), result::failure);
        DryRun.CrawledEntry entry = result.crawl();
        assertEquals(SITE + "/", entry.url());
        assertEquals(0, entry.depth());
        assertEquals("stored", entry.outcome());
        assertEquals(200, entry.status());
        assertEquals("html", entry.kind());
        assertFalse(entry.noindex());
        assertEquals(7, entry.links());
        assertEquals(List.of("/a followed", "/a seen", "/ seen", "https://elsewhere.test/x out-of-scope",
                "/search/q excepted", "not-a-url", "/b nofollow"), fates(result));
        assertEquals(DryRun.ROBOTS_NOT_READ, entry.robots());
        assertEquals("GET", result.request().method());
        assertEquals(SITE + "/", result.request().url());
        assertTrue(result.request().defaults().get("Accept").startsWith("text/html"), result.request()::toString);
        DryRun.Item item = result.items().getFirst();
        assertEquals(CrawlEntry.position(SITE + "/"), item.position());
        assertEquals(List.of("crawl", "document"), item.stored().stream().map(DryRun.Stored::key).toList());
        assertNull(item.stored().getFirst().contentType(), "the record is dc's own, of no response");
        assertTrue(item.stored().getFirst().text().contains("\"outcome\":\"stored\""), item.stored().getFirst()
                ::text);
        assertEquals("www.site.test", result.limits().host());
    }

    @Test
    void anotherUrlAtADepthIsTried() {
        DryRun.Result deep = run(html(PAGE), Map.of("url", SITE + "/deep/page", "depth", 2L));
        assertNull(deep.failure(), deep::failure);
        assertEquals(SITE + "/deep/page", deep.crawl().url());
        assertEquals(2, deep.crawl().depth());
        assertEquals(List.of("/a too-deep", "/a too-deep", "/ too-deep", "https://elsewhere.test/x out-of-scope",
                "/search/q excepted", "not-a-url", "/b nofollow"), fates(deep));
        DryRun.Result outside = run(html(PAGE), Map.of("url", "https://elsewhere.test/"));
        assertTrue(outside.failure().contains("crawl.out-of-scope"), outside::failure);
        assertNull(outside.crawl());
    }

    @Test
    void aPagesDirectivesAndARedirectAreTold() {
        DryRun.Result quiet = run(new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("text/html"),
                "X-Robots-Tag", List.of("data-collector: noindex")), PAGE.getBytes(StandardCharsets.UTF_8)), Map.of());
        assertEquals("noindex", quiet.crawl().outcome());
        assertTrue(quiet.crawl().noindex());
        assertEquals(List.of("crawl"), quiet.items().getFirst().stored().stream().map(DryRun.Stored::key).toList(),
                "noindex stores no document");
        DryRun.Result pdf = run(new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("application/pdf")),
                "%PDF-1.7\n".getBytes(StandardCharsets.UTF_8)), Map.of());
        assertEquals("not-kept", pdf.crawl().outcome());
        assertNull(pdf.crawl().links(), "a PDF's links are not read");
        DryRun.Result moved = run(new DryRun.SavedResponse(301, Map.of("Location", List.of("/moved")),
                new byte[0]), Map.of());
        assertEquals("redirect", moved.crawl().outcome());
        assertEquals("redirect.dry-run", moved.crawl().code());
        assertEquals(SITE, moved.redirect());
    }

    @Test
    void aCrawlTakesUrlAndDepthOnly() {
        DryRun.SavedResponse page = html(PAGE);
        Map<String, Object> pageArgument = Map.of("page", "1");
        assertTrue(assertThrows(DryRunRefusedException.class, () -> run(page, pageArgument))
                .getMessage().contains("takes no argument page"));
        Map<String, Object> numberUrl = Map.of("url", 1L);
        assertTrue(assertThrows(DryRunRefusedException.class, () -> run(page, numberUrl))
                .getMessage().contains("url"));
        Map<String, Object> negativeDepth = Map.of("depth", -1L);
        assertTrue(assertThrows(DryRunRefusedException.class, () -> run(page, negativeDepth))
                .getMessage().contains("depth"));
        Map<String, Object> textDepth = Map.of("depth", "2");
        assertTrue(assertThrows(DryRunRefusedException.class, () -> run(page, textDepth))
                .getMessage().contains("depth"));
    }
}
