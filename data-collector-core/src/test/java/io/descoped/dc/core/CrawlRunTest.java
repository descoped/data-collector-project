package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.SimulatedSite;
import io.descoped.dc.test.simulator.SimulatedSite.Page;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs of a crawl ({@code crawl 1}) against a site the test lays out ({@link SimulatedSite}), each from the text of a
 * specification: what the stream holds, each entry a message in the frontier's order with its record and its document;
 * the commit records of the page topic; the requests the site got; and how a run ends, at the start or on the way. The
 * golden run of the example is {@code SiteCrawlGoldenRunTest}.
 */
@ExtendWith(TestServerExtension.class)
class CrawlRunTest {

    static final String SITE = "https://www.site.test";
    static final String FILES = "https://files.site.test";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        Simulator.site().reset();
    }

    private EngineCase crawlCase() {
        EngineCase crawl = EngineCase.of(testServer);
        crawl.settings().mapping(SimulatedSite.hostMapping(testServer, SITE, FILES));
        crawl.configure("data.collector.limits.crawl-default.spacing", "PT0S");
        crawl.configure("data.collector.http.backoff.first", "PT0.01S");
        crawl.configure("data.collector.http.backoff.max", "PT0.02S");
        return crawl;
    }

    private static SimulatedSite site() {
        return Simulator.site();
    }

    // a crawl of the site, its lines in the block
    static String text(String lines) {
        return """
                specification S "s" {
                  uses api 1, crawl 1
                  topic "site"
                  source "https://www.site.test"
                  crawl site "/" {
                %s
                  }
                }
                """.formatted(lines.indent(4).stripTrailing());
    }

    static String urlset(String... paths) {
        StringBuilder xml = new StringBuilder("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        for (String path : paths) {
            xml.append("  <url><loc>").append(path.startsWith("http") ? path : SITE + path).append("</loc></url>\n");
        }
        return xml.append("</urlset>\n").toString();
    }

    static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // each message as the URL of its record, its outcome, and its keys
    static List<String> stream(EngineCase crawl) throws InterruptedException {
        List<String> lines = new ArrayList<>();
        for (Message message : crawl.messages("site")) {
            JsonNode crawlRecord = json(message.text("crawl"));
            lines.add(crawlRecord.get("url").asText().replace(SITE, "") + " " + crawlRecord.get("outcome").asText()
                    + (crawlRecord.has("code") ? " " + crawlRecord.get("code").asText() : "")
                    + (message.contents().containsKey("document") ? " +document" : ""));
        }
        return lines;
    }

    static List<JsonNode> commits(EngineCase crawl) throws InterruptedException {
        return crawl.messages("site-pages").stream().map(message -> json(message.text("commit"))).toList();
    }

    private void layOut() {
        site().serve(SITE + "/robots.txt", Page.text("""
                        User-agent: *
                        Disallow: /private
                        Sitemap: https://www.site.test/sitemap.xml
                        """))
                .serve(SITE + "/sitemap.xml", Page.xml(urlset("/a", "/private/x", "/b", "https://elsewhere.test/c",
                        "/a", "/doc.pdf", "/gone", "/moved")))
                .serve(SITE + "/", Page.html("<html><body>start</body></html>"))
                .serve(SITE + "/a", Page.html("<html><body>a</body></html>"))
                .serve(SITE + "/b", Page.of("text/plain", "b".getBytes(StandardCharsets.UTF_8)))
                .serve(SITE + "/doc.pdf", Page.of("application/pdf", "%PDF-1.7\n".getBytes(StandardCharsets.UTF_8)))
                .serve(SITE + "/gone", Page.status(410))
                .serve(SITE + "/moved", Page.redirect(301, "https://elsewhere.test/moved"));
    }

    @Test
    void aSiteIsCrawledFromItsSitemaps() throws InterruptedException {
        layOut();
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    sitemaps from robots
                    keep html, pdf"""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/ stored +document", "/a stored +document", "/b not-kept", "/doc.pdf stored +document",
                    "/gone gone", "/moved redirect crawl.left-scope"), stream(crawl));
            List<String> requests = site().requests();
            assertEquals(List.of("GET https://www.site.test/robots.txt", "GET https://www.site.test/sitemap.xml"),
                    requests.subList(0, 2), "robots.txt first, then the sitemap, then the entries");
            assertFalse(requests.contains("GET https://www.site.test/private/x"), "robots disallows it");
            assertFalse(requests.stream().anyMatch(line -> line.contains("elsewhere")), "out of the scope");
            List<JsonNode> commits = commits(crawl);
            assertEquals(2, commits.size(), "the seeding is one record, the six entries one batch");
            JsonNode seeding = commits.get(0);
            assertEquals(6, seeding.get("appended").size());
            assertTrue(seeding.get("seeded").asBoolean());
            assertEquals("read", seeding.get("sitemaps").get(0).get("outcome").asText());
            JsonNode batch = commits.get(1);
            assertEquals("[0,6]", batch.get("batch").toString());
            assertTrue(batch.get("ended").asBoolean());
            String robots = site().received().getFirst().header("Accept");
            assertTrue(robots.startsWith("text/plain"), robots);
        }
    }

    // a hop of an entry is checked as an entry is: in the scope, and where robots.txt allows it, or the override; one
    // that is not is never requested
    private void layOutRedirects() {
        site().serve(SITE + "/robots.txt", Page.text("User-agent: *\nDisallow: /private/\n"))
                .serve(FILES + "/robots.txt", Page.text("User-agent: *\nDisallow: /secret/\n"))
                .serve(SITE + "/sitemap.xml", Page.xml(urlset("/jump", "/to-files", "/fine")))
                .serve(SITE + "/", Page.html("<html>start</html>"))
                .serve(SITE + "/jump", Page.redirect(301, "/private/hidden"))
                .serve(SITE + "/to-files", Page.redirect(302, FILES + "/secret/doc"))
                .serve(SITE + "/fine", Page.redirect(302, FILES + "/open/doc"))
                .serve(SITE + "/private/hidden", Page.html("<html>hidden</html>"))
                .serve(FILES + "/secret/doc", Page.html("<html>secret</html>"))
                .serve(FILES + "/open/doc", Page.html("<html>open</html>"));
    }

    @Test
    void aRedirectToWhatRobotsDisallowsIsNotFollowed() throws InterruptedException {
        layOutRedirects();
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    within "https://files.site.test/"
                    sitemaps from "/sitemap.xml\""""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/ stored +document", "/jump redirect crawl.disallowed",
                    "/to-files redirect crawl.disallowed", "/fine stored +document"), stream(crawl));
            List<String> requests = site().requests();
            assertFalse(requests.contains("GET " + SITE + "/private/hidden"), "robots disallows it on the source");
            assertFalse(requests.contains("GET " + FILES + "/secret/doc"), "and on the second origin");
            assertTrue(requests.contains("GET " + FILES + "/open/doc"), requests::toString);
        }
    }

    // a crawl keeps the URL a redirect led to whole in the manifest, at another origin of its scope too, a signature
    // in its path and its query included: it is the document's identity, which a recrawl reads back. A request that is
    // not a crawl's stores such a hop by its origin alone (RedirectsTest)
    @Test
    void aRedirectToAnotherOriginOfTheScopeIsKeptWhole() throws InterruptedException {
        String signed = FILES + "/open/sig-in-the-path-7f3a/doc?X-Amz-Signature=sig-in-the-query-9c1d";
        site().serve(SITE + "/robots.txt", Page.text("User-agent: *\n"))
                .serve(FILES + "/robots.txt", Page.text("User-agent: *\n"))
                .serve(SITE + "/sitemap.xml", Page.xml(urlset("/fine")))
                .serve(SITE + "/", Page.html("<html>start</html>"))
                .serve(SITE + "/fine", Page.redirect(302, signed))
                .serve(signed, Page.html("<html>open</html>"));
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    within "https://files.site.test/"
                    sitemaps from "/sitemap.xml\""""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/ stored +document", "/fine stored +document"), stream(crawl));
            Message fine = crawl.messages("site").get(1);
            List<String> finalUrls = new ArrayList<>();
            json(fine.text("manifest.json")).forEach(entry -> {
                if (entry.get("metadata").has("final-url")) {
                    finalUrls.add(entry.get("metadata").get("final-url").asText());
                }
            });
            assertEquals(List.of(signed), finalUrls, fine.text("manifest.json"));
        }
    }

    @Test
    void aRedirectTheOverrideAllowsIsFollowed() throws InterruptedException {
        layOutRedirects();
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.crawl.robots-override-hosts", "*.site.test");
            Ending ending = crawl.run(text("""
                    within "/"
                    within "https://files.site.test/"
                    sitemaps from "/sitemap.xml"
                    robots allow "/private/\""""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/ stored +document", "/jump stored +document",
                    "/to-files redirect crawl.disallowed", "/fine stored +document"), stream(crawl));
            assertTrue(site().requests().contains("GET " + SITE + "/private/hidden"));
            assertFalse(site().requests().contains("GET " + FILES + "/secret/doc"), "the override is for its prefix");
        }
    }

    // a host of the scope the text gives no limits has the crawl's defaults: here a start every 200 ms; a host with a
    // limits block has its own, without that spacing
    @Test
    void aHostWithoutLimitsHasTheCrawlDefaults() throws InterruptedException {
        List<String> paths = IntStream.range(0, 6).mapToObj(i -> "/d" + i).toList();
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/sitemap.xml", Page.xml(urlset(paths.toArray(String[]::new))))
                .serve(SITE + "/", Page.html("<html>start</html>"));
        paths.forEach(path -> site().serve(SITE + path, Page.html("<html>" + path + "</html>")));
        String text = text("""
                within "/"
                sitemaps from "/sitemap.xml\"""");
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.limits.crawl-default.spacing", "PT0.2S");
            crawl.configure("data.collector.worker.threads", "8");
            assertEquals(WorkerStatus.COMPLETED, crawl.run(text).status());
            List<Long> starts = site().received().stream().map(SimulatedSite.Request::nanos).toList();
            for (int i = 1; i < starts.size(); i++) {
                long gap = starts.get(i) - starts.get(i - 1);
                assertTrue(gap >= TimeUnit.MILLISECONDS.toNanos(190), "the default spacing: " + gap);
            }
        }
        site().forgetRequests();
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.limits.crawl-default.spacing", "PT0.2S");
            crawl.configure("data.collector.worker.threads", "8");
            String limited = text.replace("source \"https://www.site.test\"",
                    "source \"https://www.site.test\" {\n    limits {\n      at most 8 at once\n    }\n  }");
            assertEquals(WorkerStatus.COMPLETED, crawl.run(limited).status());
            List<Long> starts = site().received().stream().map(SimulatedSite.Request::nanos).toList();
            long took = starts.getLast() - starts.getFirst();
            assertTrue(took < TimeUnit.MILLISECONDS.toNanos(190L * (starts.size() - 1)), "no default spacing: " + took);
        }
    }

    @Test
    void anEndedCrawlRunsAgainWithNothingNew() throws InterruptedException {
        layOut();
        try (EngineCase crawl = crawlCase()) {
            String text = text("""
                    within "/"
                    sitemaps from robots""");
            assertEquals(WorkerStatus.COMPLETED, crawl.run(text).status());
            int messages = crawl.messages("site").size();
            site().forgetRequests();
            Ending again = crawl.run(text);
            assertEquals(WorkerStatus.COMPLETED, again.status(), again.causes()::toString);
            assertEquals(messages, crawl.messages("site").size());
            assertEquals(List.of(), site().requests(), "nothing is sent");
        }
    }

    @Test
    void aCrawlOfOtherValuesIsRefusedOnTheTopic() throws InterruptedException {
        layOut();
        try (EngineCase crawl = crawlCase()) {
            assertEquals(WorkerStatus.COMPLETED, crawl.run(text("""
                    within "/"
                    sitemaps from robots""")).status());
            site().forgetRequests();
            Ending other = crawl.run(text("""
                    within "/"
                    sitemaps from robots
                    pages at most 3"""));
            assertEquals(WorkerStatus.FAILED, other.status());
            assertTrue(other.causes().toString().contains("give the run a new topic"), other.causes()::toString);
            assertEquals(List.of(), site().requests(), "refused before anything is sent");
        }
    }

    @Test
    void aRobotsTxtThatCannotBeReadFailsTheRunBeforeAPageIsFetched() throws InterruptedException {
        layOut();
        site().serve(SITE + "/robots.txt", Page.status(503));
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    sitemaps from robots"""));
            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().getFirst().contains("The robots.txt of www.site.test cannot be read"),
                    ending.causes()::toString);
            assertTrue(site().requests().stream().allMatch(line -> line.endsWith("/robots.txt")), site().requests()
                    ::toString);
            assertEquals(List.of(), crawl.messages("site"));
            assertEquals(List.of(), crawl.messages("site-pages"));
        }
    }

    // RFC 9309: five redirects at least, and only the answer at their end counts; one not followed is a file that
    // cannot be read, which never opens the site
    @Test
    void robotsTxtIsReadThroughFiveRedirectsAndNoMore() throws InterruptedException {
        layOut();
        for (int i = 1; i <= 5; i++) {
            site().serve(SITE + "/robots" + i, Page.redirect(302, SITE + "/robots" + (i + 1)));
        }
        site().serve(SITE + "/robots.txt", Page.redirect(301, SITE + "/robots1"));
        site().serve(SITE + "/robots6", Page.status(404));
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.http.redirects.max", "1");
            Ending ending = crawl.run(text("""
                    within "/"
                    sitemaps from "/sitemap.xml\""""));
            assertEquals(WorkerStatus.FAILED, ending.status(), "six redirects are one too many");
            assertTrue(ending.causes().getFirst().contains("cannot be read"), ending.causes()::toString);
        }
        site().forgetRequests();
        site().serve(SITE + "/robots.txt", Page.redirect(301, SITE + "/robots2"));
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.http.redirects.max", "1");
            Ending ending = crawl.run(text("""
                    within "/"
                    sitemaps from "/sitemap.xml\""""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            // robots6 is a 404: no file, everything allowed, /private/x too
            List<String> stream = stream(crawl);
            assertTrue(stream.contains("/private/x gone"), stream::toString);
        }
    }

    @Test
    void anOverrideOfAListedHostFetchesWhatRobotsDisallows() throws InterruptedException {
        layOut();
        site().serve(SITE + "/private/x", Page.html("<html>x</html>"));
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.crawl.robots-override-hosts", "*.site.test");
            Ending ending = crawl.run(text("""
                    within "/"
                    sitemaps from robots
                    robots allow "/private/\""""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertTrue(stream(crawl).contains("/private/x stored +document"));
            JsonNode crawlRecord = crawl.messages("site").stream().map(message -> json(message.text("crawl")))
                    .filter(node -> node.get("url").asText().endsWith("/private/x")).findFirst().orElseThrow();
            assertEquals("overridden", crawlRecord.get("robots").asText(), "the record says it");
            JsonNode allowed = json(crawl.messages("site").getFirst().text("crawl"));
            assertNull(allowed.get("robots"), "an entry robots allows says nothing");
        }
    }

    @Test
    void anOverrideOfAHostTheOperatorDoesNotListIsRefusedBeforeTheRun() throws InterruptedException {
        layOut();
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.crawl.robots-override-hosts", "files.site.test");
            Ending ending = crawl.run(text("""
                    within "/"
                    sitemaps from robots
                    robots allow "/private/\""""));
            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().toString().contains("does not list in data.collector.crawl"
                    + ".robots-override-hosts"), ending.causes()::toString);
            assertFalse(ending.causes().toString().contains("/private"), "no path in the message");
            assertEquals(List.of(), site().requests());
        }
    }

    @Test
    void anOverrideAtTheRootBypassesARobotsTxtThatCannotBeRead() throws InterruptedException {
        layOut();
        site().serve(SITE + "/robots.txt", Page.status(500));
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.crawl.robots-override-hosts", "www.site.test");
            Ending ending = crawl.run(text("""
                    within "/"
                    sitemaps from "/sitemap.xml"
                    robots allow "/\""""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertTrue(crawl.messages("site").stream().map(message -> json(message.text("crawl")))
                    .allMatch(crawlRecord -> "overridden".equals(crawlRecord.path("robots").asText())));
        }
    }

    @Test
    void aCrawlDelayAboveTheMostFailsTheRunAtTheStart() throws InterruptedException {
        layOut();
        site().serve(SITE + "/robots.txt", Page.text("User-agent: *\nCrawl-delay: 60\n"));
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    sitemaps from "/sitemap.xml\""""));
            assertEquals(WorkerStatus.FAILED, ending.status());
            String causes = ending.causes().toString();
            assertTrue(causes.contains("www.site.test") && causes.contains("data.collector.crawl.max-crawl-delay"),
                    causes);
            assertEquals(List.of("GET https://www.site.test/robots.txt"), site().requests());
        }
    }

    @Test
    void tenFailedEntriesInARowFailTheRun() throws InterruptedException {
        List<String> paths = IntStream.range(0, 14).mapToObj(i -> "/e" + i).toList();
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/sitemap.xml", Page.xml(urlset(paths.toArray(String[]::new))))
                .serve(SITE + "/", Page.html("<html>start</html>"));
        paths.forEach(path -> site().serve(SITE + path, Page.status(500)));
        site().serve(SITE + "/e0", Page.html("<html>e0</html>"));
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    sitemaps from "/sitemap.xml\""""));
            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().getFirst().contains("10 entries in a row that failed"), ending.causes()
                    ::toString);
            List<String> stream = stream(crawl);
            assertEquals(List.of("/ stored +document", "/e0 stored +document", "/e1 failed", "/e2 failed",
                    "/e3 failed", "/e4 failed", "/e5 failed", "/e6 failed", "/e7 failed", "/e8 failed",
                    "/e9 failed"), stream, "the tenth is not released");
        }
    }

    // the entries that failed at the end of a committed batch count on in a resume: a site still down fails the
    // resume at its first entry, writing nothing, whatever batch the run before it stopped in; once the site answers,
    // the resume goes on (made-up crawl 2243 of seed 7, smaller)
    @Test
    void theFailedEntriesInARowCountOnAcrossAResume() throws InterruptedException {
        List<String> paths = IntStream.range(0, 20).mapToObj(i -> "/e" + i).toList();
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/sitemap.xml", Page.xml(urlset(paths.toArray(String[]::new))))
                .serve(SITE + "/", Page.html("<html>start</html>"));
        paths.forEach(path -> site().serve(SITE + path, Page.html("<html>" + path + "</html>")));
        // the first batch is / and /e0 to /e14: it ends with two entries that fail, and the next starts with a third
        site().serve(SITE + "/e13", Page.status(500)).serve(SITE + "/e14", Page.status(500))
                .serve(SITE + "/e15", Page.status(500));
        String text = text("""
                within "/"
                sitemaps from "/sitemap.xml\"""");
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.crawl.failures-in-a-row", "3");
            Ending failed = crawl.run(text);
            assertEquals(WorkerStatus.FAILED, failed.status());
            assertTrue(failed.causes().getFirst().contains("3 entries in a row that failed"), failed.causes()
                    ::toString);
            assertEquals(16, crawl.messages("site").size(), "the first batch, the third failed entry not released");
            List<JsonNode> records = commits(crawl);
            assertEquals(2, records.size());
            assertEquals(2, records.get(1).get("failing").asInt(), "the batch ends with two entries that failed");

            site().forgetRequests();
            Ending stillDown = crawl.run(text);
            assertEquals(WorkerStatus.FAILED, stillDown.status(), "the count goes on from the commit");
            assertTrue(stillDown.causes().getFirst().contains("3 entries in a row that failed"), stillDown.causes()
                    ::toString);
            assertEquals(16, crawl.messages("site").size(), "nothing more written");
            assertEquals(2, commits(crawl).size());

            site().serve(SITE + "/e15", Page.html("<html>/e15</html>"));
            Ending answered = crawl.run(text);
            assertEquals(WorkerStatus.COMPLETED, answered.status(), answered.causes()::toString);
            List<String> stream = stream(crawl);
            assertEquals(List.of("/e13 failed", "/e14 failed", "/e15 stored +document", "/e16 stored +document"),
                    stream.subList(14, 18));
            assertEquals(21, stream.size());
        }
    }

    @Test
    void theTaskLimitCountsTheEntriesStarted() throws InterruptedException {
        List<String> paths = IntStream.range(0, 40).mapToObj(i -> "/p" + i).toList();
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/sitemap.xml", Page.xml(urlset(paths.toArray(String[]::new))))
                .serve(SITE + "/", Page.html("<html>start</html>"));
        paths.forEach(path -> site().serve(SITE + path, Page.html("<html>" + path + "</html>")));
        try (EngineCase crawl = crawlCase()) {
            crawl.settings().stopAtNumberOfIterations(20);
            String text = text("""
                    within "/"
                    sitemaps from "/sitemap.xml\"""");
            Ending ending = crawl.run(text);
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(20, crawl.messages("site").size(), "the limit counts the entries started");
            assertEquals(2, crawl.messages("site-pages").size(), "the seeding and the first batch: the second, cut,"
                    + " does not commit");
            crawl.settings().stopAtNumberOfIterations(null);
            site().forgetRequests();
            Ending rest = crawl.run(text);
            assertEquals(WorkerStatus.COMPLETED, rest.status(), rest.causes()::toString);
            List<String> stream = stream(crawl);
            assertEquals(41, stream.size());
            assertEquals(41, stream.stream().distinct().count(), "each position once");
            assertEquals("/p15 stored +document", stream.get(16));
            assertTrue(site().requests().contains("GET https://www.site.test/p15"), "the batch after the commit again");
            assertFalse(site().requests().contains("GET https://www.site.test/p14"), "nothing of a committed batch");
        }
    }

    // 20 000 entries in two sitemaps: the seeding is two records, and a run that failed after the first resumes the
    // seeding, reads the sitemaps again, and writes the records the run that did not fail writes
    @Test
    void aLongSeedingResumesAfterItsFirstRecord() throws InterruptedException {
        List<String> first = IntStream.range(0, 17_000).mapToObj(i -> "/one/" + i).toList();
        List<String> second = IntStream.range(0, 2_999).mapToObj(i -> "/two/" + i).toList();
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/one.xml", Page.xml(urlset(first.toArray(String[]::new))))
                .serve(SITE + "/two.xml", Page.status(503))
                .serve(SITE + "/", Page.html("<html>start</html>"));
        String text = text("""
                within "/"
                sitemaps from "/one.xml", "/two.xml"
                pages at most 20000""");
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.crawl.max-pages", "20000");
            Ending stopped = crawl.run(text);
            assertEquals(WorkerStatus.FAILED, stopped.status(), "the second sitemap cannot be read at first");
            List<JsonNode> records = commits(crawl);
            assertEquals(1, records.size());
            assertEquals(16_384, records.getFirst().get("appended").size());
            assertEquals(List.of(), crawl.messages("site"));
            assertNull(records.getFirst().get("sitemaps"), "one.xml is reported when it is read to its end");

            site().serve(SITE + "/two.xml", Page.xml(urlset(second.toArray(String[]::new))));
            crawl.settings().stopAtNumberOfIterations(2);
            Ending resumed = crawl.run(text);
            assertEquals(WorkerStatus.COMPLETED, resumed.status(), resumed.causes()::toString);
            records = commits(crawl);
            assertEquals(2, records.size(), "the seeding's second record; the limit cut the first batch");
            assertEquals(20_000 - 16_384, records.get(1).get("appended").size());
            assertTrue(records.get(1).get("seeded").asBoolean());
            assertEquals("[\"" + SITE + "/one.xml\",\"" + SITE + "/two.xml\"]", sitemaps(records),
                    "each sitemap reported once");
        }
    }

    private static String sitemaps(List<JsonNode> records) {
        List<String> urls = new ArrayList<>();
        records.forEach(crawlRecord -> crawlRecord.path("sitemaps").forEach(report -> urls.add("\""
                + report.get("url").asText() + "\"")));
        return urls.toString().replace(" ", "");
    }
}
