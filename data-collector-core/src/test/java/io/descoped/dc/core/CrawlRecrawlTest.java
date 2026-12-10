package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.core.crawl.CrawlEntry;
import io.descoped.dc.core.executor.ParameterException;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static io.descoped.dc.core.CrawlRunTest.SITE;
import static io.descoped.dc.core.CrawlRunTest.json;
import static io.descoped.dc.core.CrawlRunTest.text;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Recrawls: a run of a crawl told an earlier crawl's topic ({@code previous}), against a site the test lays out
 * ({@link SimulatedSite}), which answers conditional requests as a server does. What a caller sees: each entry's message
 * (its record, and its document only when it is not the earlier one), the requests the site got with their conditions,
 * and how the run ended.
 */
@ExtendWith(TestServerExtension.class)
class CrawlRecrawlTest {

    private static final Instant FIRST = Instant.parse("2026-12-01T10:00:00Z");

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        Simulator.site().reset();
    }

    private static SimulatedSite site() {
        return Simulator.site();
    }

    private EngineCase crawlCase() {
        EngineCase crawl = EngineCase.of(testServer);
        crawl.settings().mapping(SimulatedSite.hostMapping(testServer, SITE));
        crawl.configure("data.collector.limits.crawl-default.spacing", "PT0S");
        crawl.configure("data.collector.http.backoff.first", "PT0.01S");
        crawl.configure("data.collector.http.backoff.max", "PT0.02S");
        return crawl;
    }

    // runs the text into a topic, compared with an earlier one, or with none; the site forgets the requests before
    private static Ending crawl(EngineCase crawl, String text, String topic, String previous)
            throws InterruptedException {
        site().forgetRequests();
        crawl.settings().topic(topic).previous(previous);
        return crawl.run(text);
    }

    private static void completes(EngineCase crawl, String text, String topic, String previous)
            throws InterruptedException {
        Ending ending = crawl(crawl, text, topic, previous);
        assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
    }

    private static Page html(String body) {
        return Page.html("<html><body>" + body + "</body></html>");
    }

    private static Page tagged(String body, String etag) {
        return html(body).with("ETag", "\"" + etag + "\"");
    }

    private static String links(String... paths) {
        return IntStream.range(0, paths.length).mapToObj(i -> "<a href=\"" + paths[i] + "\">" + i + "</a>")
                .collect(Collectors.joining());
    }

    private static void sitemap(String... paths) {
        site().serve(SITE + "/sitemap.xml", Page.xml(CrawlRunTest.urlset(paths)));
    }

    // a sitemap of paths with their lastmods, null for none
    private static void dated(Map<String, String> lastmods) {
        StringBuilder xml = new StringBuilder("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        lastmods.forEach((path, lastmod) -> xml.append("  <url><loc>").append(SITE).append(path).append("</loc>")
                .append(lastmod == null ? "" : "<lastmod>" + lastmod + "</lastmod>").append("</url>\n"));
        site().serve(SITE + "/sitemap.xml", Page.xml(xml.append("</urlset>\n").toString()));
    }

    private static Map<String, JsonNode> records(EngineCase crawl, String topic) throws InterruptedException {
        Map<String, JsonNode> records = new LinkedHashMap<>();
        for (Message message : crawl.messages(topic)) {
            records.put(json(message.text("crawl")).get("url").asText().replace(SITE, ""), json(message.text("crawl")));
        }
        return records;
    }

    // each message as its path, its outcome and status, then +document, or the topic that holds the document
    private static List<String> stream(EngineCase crawl, String topic) throws InterruptedException {
        List<String> lines = new ArrayList<>();
        for (Message message : crawl.messages(topic)) {
            JsonNode crawlRecord = json(message.text("crawl"));
            if (crawlRecord.has("document")) {
                assertEquals(message.position(), crawlRecord.get("document").get("position").asText());
            }
            lines.add(crawlRecord.get("url").asText().replace(SITE, "") + " " + crawlRecord.get("outcome").asText()
                    + (crawlRecord.has("status") ? " " + crawlRecord.get("status").asInt() : "")
                    + (message.contents().containsKey("document") ? " +document" : "")
                    + (crawlRecord.has("document") ? " in " + crawlRecord.get("document").get("topic").asText() : ""));
        }
        return lines;
    }

    // the conditions of the requests the site got for a path, each request as its method and what it asked with
    private static List<String> asked(String path) {
        return site().received().stream().filter(request -> request.url().equals(SITE + path))
                .map(request -> request.method()
                        + (request.header("If-None-Match") == null ? "" : " match " + request.header("If-None-Match"))
                        + (request.header("If-Modified-Since") == null ? ""
                        : " since " + request.header("If-Modified-Since")))
                .toList();
    }

    private static final String FROM_SITEMAP = """
            within "/"
            sitemaps from "/sitemap.xml\"""";

    private static final String DATE = "Tue, 01 Dec 2026 08:00:00 GMT";

    @Test
    void aRecrawlOfAnUnchangedSiteAsksWithConditionsAndStoresNothing() throws InterruptedException {
        site().serve(SITE + "/", tagged("start", "s1"))
                .serve(SITE + "/a", tagged("a", "a1").with("Last-Modified", DATE))
                .serve(SITE + "/b", html("b").with("Last-Modified", DATE))
                .serve(SITE + "/c", html("c"));
        sitemap("/a", "/b", "/c");
        try (EngineCase crawl = crawlCase()) {
            completes(crawl, text(FROM_SITEMAP), "one", null);
            completes(crawl, text(FROM_SITEMAP), "two", "one");

            assertEquals(List.of("/ unchanged 304 in one", "/a unchanged 304 in one", "/b unchanged 304 in one",
                    "/c unchanged 200 in one"), stream(crawl, "two"));
            assertEquals(List.of("GET match \"s1\""), asked("/"));
            assertEquals(List.of("GET match \"a1\" since " + DATE), asked("/a"));
            assertEquals(List.of("GET since " + DATE), asked("/b"));
            assertEquals(List.of("GET"), asked("/c"), "nothing to ask with: asked, and compared by its bytes");
            assertEquals(List.of("GET"), asked("/robots.txt"));
            assertEquals(List.of("GET"), asked("/sitemap.xml"));

            JsonNode a = records(crawl, "two").get("/a");
            assertEquals("\"a1\"", a.get("etag").asText());
            assertEquals(DATE, a.get("last-modified").asText());
            assertEquals("html", a.get("kind").asText());
            Message stored = crawl.messages("one").get(1);
            assertTrue(stored.text("manifest.json").contains("\"sha-256\":\"" + a.get("sha-256").asText() + "\""));
            assertFalse(a.has("requested"), "no revisit after, no time");

            JsonNode first = json(crawl.messages("two-pages").getFirst().text("commit"));
            assertTrue(first.has("base"));
            assertFalse(first.has("started"));
            assertFalse(json(crawl.messages("one-pages").getFirst().text("commit")).has("base"),
                    "a crawl that is no recrawl keeps its records as they were");
        }
    }

    @Test
    void changedNewAndRemovedPages() throws InterruptedException {
        site().serve(SITE + "/", tagged("start", "s1"))
                .serve(SITE + "/changed", tagged("before", "c1"))
                .serve(SITE + "/removed", tagged("removed", "r1"))
                .serve(SITE + "/bytes", html("before"))
                .serve(SITE + "/gone", tagged("here", "g1"))
                .serve(SITE + "/back", Page.status(410))
                .serve(SITE + "/hidden", tagged("hidden", "h1").with("X-Robots-Tag", "noindex"))
                .serve(SITE + "/failed", Page.status(500));
        sitemap("/changed", "/removed", "/bytes", "/gone", "/back", "/hidden", "/failed");
        try (EngineCase crawl = crawlCase()) {
            completes(crawl, text(FROM_SITEMAP), "one", null);
            site().serve(SITE + "/changed", tagged("after", "c2"))
                    .serve(SITE + "/bytes", html("after"))
                    .serve(SITE + "/gone", Page.status(404))
                    .serve(SITE + "/back", tagged("back", "b1"))
                    .serve(SITE + "/hidden", tagged("hidden", "h1"))
                    .serve(SITE + "/failed", tagged("failed", "f1"))
                    .serve(SITE + "/new", tagged("new", "n1"));
            sitemap("/changed", "/bytes", "/gone", "/back", "/hidden", "/failed", "/new");
            completes(crawl, text(FROM_SITEMAP), "two", "one");

            assertEquals(List.of("/ unchanged 304 in one", "/changed stored 200 +document",
                    "/bytes stored 200 +document", "/gone gone 404", "/back stored 200 +document",
                    "/hidden stored 200 +document", "/failed stored 200 +document", "/new stored 200 +document"),
                    stream(crawl, "two"));
            // what the earlier crawl had no document of is asked without conditions; what the site no longer lists is
            // not asked
            assertEquals(List.of("GET match \"c1\""), asked("/changed"));
            assertEquals(List.of("GET"), asked("/back"));
            assertEquals(List.of("GET"), asked("/hidden"));
            assertEquals(List.of("GET"), asked("/failed"));
            assertEquals(List.of(), asked("/removed"));
        }
    }

    @Test
    void aChainOfRecrawlsPointsToTheCrawlThatStoredEachDocument() throws InterruptedException {
        site().serve(SITE + "/", tagged("start", "s1"))
                .serve(SITE + "/a", tagged("a", "a1"))
                .serve(SITE + "/b", tagged("b", "b1"))
                .serve(SITE + "/c", html("c"));
        sitemap("/a", "/b", "/c");
        try (EngineCase crawl = crawlCase()) {
            completes(crawl, text(FROM_SITEMAP), "one", null);
            site().serve(SITE + "/b", tagged("b again", "b2"));
            completes(crawl, text(FROM_SITEMAP), "two", "one");
            completes(crawl, text(FROM_SITEMAP), "three", "two");

            assertEquals(List.of("/ unchanged 304 in one", "/a unchanged 304 in one", "/b unchanged 304 in two",
                    "/c unchanged 200 in one"), stream(crawl, "three"));
            assertEquals(List.of("GET match \"a1\""), asked("/a"));
            assertEquals(List.of("GET match \"b2\""), asked("/b"));
        }
    }

    private static final String FOLLOWING = """
            within "/"
            follow links to depth 2""";

    private static void layOutLinked() {
        site().serve(SITE + "/", tagged(links("/a", "/b", "https://elsewhere.test/x", "mailto:a@b.test")
                        + "<a rel=\"nofollow\" href=\"/no\">no</a>", "s1"))
                .serve(SITE + "/a", tagged(links("/c", "/"), "a1"))
                .serve(SITE + "/b", tagged(links("/c", "/d"), "b1"))
                .serve(SITE + "/c", tagged(links("/too-deep"), "c1"))
                .serve(SITE + "/d", tagged("d", "d1"));
    }

    // the records without what says where the document came from
    private static List<String> frontier(EngineCase crawl, String topic) throws InterruptedException {
        List<String> entries = new ArrayList<>();
        for (JsonNode crawlRecord : records(crawl, topic).values()) {
            ObjectNode entry = ((ObjectNode) crawlRecord).deepCopy();
            entry.remove(List.of("outcome", "status", "document", "etag", "last-modified", "sha-256", "final-url"));
            entries.add(entry.toString());
        }
        return entries;
    }

    @Test
    void theLinksOfAnUnchangedPageAreThoseItsRecordListsWithTheFatesOfNow() throws InterruptedException {
        layOutLinked();
        try (EngineCase crawl = crawlCase()) {
            completes(crawl, text(FOLLOWING), "one", null);
            completes(crawl, text(FOLLOWING), "two", "one");
            assertEquals(List.of("/ unchanged 304 in one", "/a unchanged 304 in one", "/b unchanged 304 in one",
                    "/c unchanged 304 in one", "/d unchanged 304 in one"), stream(crawl, "two"));
            assertEquals(frontier(crawl, "one"), frontier(crawl, "two"));

            // robots.txt now disallows /b, and /a links a new page: a recrawl follows as a full crawl does
            site().serve(SITE + "/robots.txt", Page.text("User-agent: *\nDisallow: /b\n"))
                    .serve(SITE + "/a", tagged(links("/c", "/new"), "a2"))
                    .serve(SITE + "/new", tagged("new", "n1"));
            completes(crawl, text(FOLLOWING), "three", "two");
            assertEquals(List.of("/ unchanged 304 in one", "/a stored 200 +document", "/c unchanged 304 in one",
                    "/new stored 200 +document"), stream(crawl, "three"));
            assertEquals(List.of(), asked("/b"));
            assertEquals(List.of(), asked("/no"), "a link with rel=nofollow stays one");
            completes(crawl, text(FOLLOWING), "full", null);
            assertEquals(frontier(crawl, "full"), frontier(crawl, "three"));
        }
    }

    @Test
    void theDirectivesOfANotModifiedAnswerHold() throws InterruptedException {
        site().serve(SITE + "/", tagged(links("/a"), "s1"))
                .serve(SITE + "/a", tagged("a", "a1"));
        try (EngineCase crawl = crawlCase()) {
            completes(crawl, text(FOLLOWING), "one", null);
            site().serve(SITE + "/", tagged(links("/a"), "s1").with("X-Robots-Tag", "nofollow"));
            completes(crawl, text(FOLLOWING), "two", "one");
            assertEquals(List.of("/ unchanged 304 in one"), stream(crawl, "two"));
            assertEquals("nofollow", records(crawl, "two").get("/").get("links").get("listed").get(0).get("fate")
                    .asText());

            site().serve(SITE + "/", tagged(links("/a"), "s1").with("X-Robots-Tag", "noindex"));
            completes(crawl, text(FOLLOWING), "three", "one");
            assertEquals(List.of("/ noindex 304", "/a unchanged 304 in one"), stream(crawl, "three"));
        }
    }

    @Test
    void aPageWhoseRecordDoesNotListEveryLinkIsAskedInFull() throws InterruptedException {
        List<String> many = new ArrayList<>(IntStream.range(0, 4096)
                .mapToObj(i -> "https://elsewhere.test/" + i).toList());
        many.add("/last");
        site().serve(SITE + "/", tagged(links(many.toArray(String[]::new)), "s1"))
                .serve(SITE + "/last", tagged("last", "l1"));
        try (EngineCase crawl = crawlCase()) {
            completes(crawl, text(FOLLOWING), "one", null);
            completes(crawl, text(FOLLOWING), "two", "one");
            assertEquals(List.of("/ unchanged 200 in one", "/last unchanged 304 in one"), stream(crawl, "two"));
            assertEquals(List.of("GET"), asked("/"));
            assertEquals(4097, records(crawl, "two").get("/").get("links").get("total").asInt());
        }
    }

    @Test
    void anEarlierCrawlOfOtherValuesGivesNoConditionsAndStillNothingTwice() throws InterruptedException {
        layOutLinked();
        try (EngineCase crawl = crawlCase()) {
            completes(crawl, text(FOLLOWING), "one", null);
            completes(crawl, text(FOLLOWING + "\npages at most 50"), "two", "one");
            assertEquals(List.of("/ unchanged 200 in one", "/a unchanged 200 in one", "/b unchanged 200 in one",
                    "/c unchanged 200 in one", "/d unchanged 200 in one"), stream(crawl, "two"));
            assertTrue(site().received().stream().allMatch(request -> request.header("If-None-Match") == null));
            // the next recrawl of the same values asks with conditions again
            completes(crawl, text(FOLLOWING + "\npages at most 50"), "three", "two");
            assertEquals(List.of("GET match \"a1\""), asked("/a"));
        }
    }

    @Test
    void aRedirectedEntryAsksWithConditionsAtTheUrlThatGaveThem() throws InterruptedException {
        site().serve(SITE + "/", tagged("start", "s1"))
                .serve(SITE + "/moved", Page.redirect(301, "/target"))
                .serve(SITE + "/target", tagged("target", "t1"));
        sitemap("/moved");
        try (EngineCase crawl = crawlCase()) {
            completes(crawl, text(FROM_SITEMAP), "one", null);
            completes(crawl, text(FROM_SITEMAP), "two", "one");
            completes(crawl, text(FROM_SITEMAP), "three", "two");
            assertEquals(List.of("/ unchanged 304 in one", "/moved unchanged 304 in one"), stream(crawl, "three"));
            assertEquals(List.of("GET"), asked("/moved"));
            assertEquals(List.of("GET match \"t1\""), asked("/target"));
            assertEquals(SITE + "/target", records(crawl, "three").get("/moved").get("final-url").asText());

            // it leads elsewhere now: that URL is not asked about the other's ETag
            site().serve(SITE + "/moved", Page.redirect(301, "/other"))
                    .serve(SITE + "/other", tagged("other", "t1"));
            completes(crawl, text(FROM_SITEMAP), "four", "three");
            assertEquals(List.of("/ unchanged 304 in one", "/moved stored 200 +document"), stream(crawl, "four"));
            assertEquals(List.of("GET"), asked("/other"));
        }
    }

    private static final String RESTING = """
            within "/"
            sitemaps from "/sitemap.xml"
            follow links to depth 1
            revisit after 7 days""";

    private static void at(EngineCase crawl, int days) {
        crawl.settings().clock(Clock.fixed(FIRST.plus(days, ChronoUnit.DAYS), ZoneOffset.UTC));
    }

    private static void layOutDated(String b) {
        Map<String, String> lastmods = new LinkedHashMap<>();
        lastmods.put("/a", "2026-11-01");
        lastmods.put("/b", b);
        lastmods.put("/c", null);
        dated(lastmods);
    }

    @Test
    void anEntryThatRestsIsNotAskedFor() throws InterruptedException {
        site().serve(SITE + "/", tagged("start", "s1"))
                .serve(SITE + "/a", tagged(links("/linked"), "a1"))
                .serve(SITE + "/b", tagged("b", "b1"))
                .serve(SITE + "/c", tagged("c", "c1"))
                .serve(SITE + "/linked", tagged("linked", "l1"));
        layOutDated("2026-11-01");
        try (EngineCase crawl = crawlCase()) {
            at(crawl, 0);
            completes(crawl, text(RESTING), "one", null);
            assertEquals(FIRST.toString(), records(crawl, "one").get("/a").get("requested").asText());
            assertEquals(FIRST.toString(), json(crawl.messages("one-pages").getFirst().text("commit")).get("started")
                    .asText());

            at(crawl, 3);
            layOutDated("2026-12-03");
            completes(crawl, text(RESTING), "two", "one");
            assertEquals(List.of("/ unchanged 304 in one", "/a unchanged in one", "/b unchanged 304 in one",
                    "/c unchanged 304 in one", "/linked unchanged 304 in one"), stream(crawl, "two"));
            assertEquals(List.of(), asked("/a"), "its lastmod is the same and it was asked for three days ago");
            assertEquals(List.of("GET match \"b1\""), asked("/b"), "its lastmod changed");
            assertEquals(List.of("GET match \"c1\""), asked("/c"), "it has no lastmod");
            String second = FIRST.plus(3, ChronoUnit.DAYS).toString();
            Map<String, JsonNode> two = records(crawl, "two");
            assertEquals(FIRST.toString(), two.get("/a").get("requested").asText(), "carried on, not asked anew");
            assertEquals(second, two.get("/b").get("requested").asText());
            assertEquals("followed", two.get("/a").get("links").get("listed").get(0).get("fate").asText());

            // eight days after /a was last asked for, five after the crawl before this one
            at(crawl, 8);
            completes(crawl, text(RESTING), "three", "two");
            assertEquals(List.of("GET match \"a1\""), asked("/a"));
            assertEquals(List.of(), asked("/b"), "asked five days ago, with the lastmod it has");
        }
    }

    @Test
    void anEntryNothingWasAskedForNeitherAddsToNorEndsTheFailuresInARow() throws InterruptedException {
        site().serve(SITE + "/", html("start"))
                .serve(SITE + "/rests", html("rests"))
                .serve(SITE + "/rests-too", html("rests too"));
        Map<String, String> lastmods = new LinkedHashMap<>();
        for (String path : List.of("/x1", "/rests", "/x2", "/rests-too", "/x3")) {
            site().serve(SITE + path, html(path));
            lastmods.put(path, "2026-11-01");
        }
        dated(lastmods);
        String lines = """
                within "/"
                sitemaps from "/sitemap.xml"
                revisit after 7 days""";
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.crawl.failures-in-a-row", "3");
            at(crawl, 0);
            completes(crawl, text(lines), "one", null);
            for (String path : List.of("/x1", "/x2", "/x3")) {
                site().serve(SITE + path, Page.status(500));
                lastmods.put(path, "2026-12-02");
            }
            site().serve(SITE + "/", Page.status(500));
            dated(lastmods);
            at(crawl, 1);
            Ending ending = crawl(crawl, text(lines), "two", "one");
            // / and /x1 failed, /rests says nothing, /x2 is the third
            assertEquals(WorkerStatus.FAILED, ending.status());
            assertEquals(List.of("/ failed", "/x1 failed", "/rests unchanged in one"), stream(crawl, "two"));
        }
    }

    // the records and the commits of a topic, as JSON text
    private static List<String> written(EngineCase crawl, String topic) throws InterruptedException {
        List<String> written = new ArrayList<>();
        for (Message message : crawl.messages(topic)) {
            written.add(message.position() + " " + message.text("crawl")
                    + (message.contents().containsKey("document") ? " " + message.text("document") : ""));
        }
        for (Message message : crawl.messages(topic + "-pages")) {
            written.add(message.text("commit"));
        }
        return written;
    }

    // 40 pages in a sitemap, of which some link a page of their own, some rest, some change, and some have no ETag
    private static void layOutMany(boolean changed) {
        Map<String, String> lastmods = new LinkedHashMap<>();
        for (int i = 0; i < 40; i++) {
            String path = "/p" + i;
            String body = (i % 3 == 0 ? links("/l" + i, "/p" + (i + 1) % 40) : "page " + i)
                    + (changed && i % 7 == 0 ? " changed" : "");
            site().serve(SITE + path, i % 5 == 0 ? html(body) : tagged(body, path + (changed && i % 7 == 0 ? "b" : "a")));
            if (i % 3 == 0) {
                site().serve(SITE + "/l" + i, tagged("linked " + i, "l" + i));
            }
            lastmods.put(path, i % 2 == 0 ? changed && i % 7 == 0 ? "2026-12-02" : "2026-11-01" : null);
        }
        site().serve(SITE + "/", tagged("start", "s1"));
        dated(lastmods);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4, 16})
    void aResumedRecrawlWritesWhatAnUninterruptedOneWrites(int threads) throws InterruptedException {
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.worker.threads", String.valueOf(threads));
            crawl.configure("data.collector.limits.crawl-default.at-once", "16");
            layOutMany(false);
            at(crawl, 0);
            completes(crawl, text(RESTING), "one", null);
            layOutMany(true);
            at(crawl, 2);
            completes(crawl, text(RESTING), "two", "one");
            List<String> whole = written(crawl, "two");
            assertTrue(whole.stream().anyMatch(line -> line.contains("\"unchanged\",\"status\":304")));
            assertTrue(whole.stream().anyMatch(line -> line.contains("\"outcome\":\"unchanged\",\"kind\"")));
            assertTrue(whole.stream().anyMatch(line -> line.contains("\"outcome\":\"stored\"")));

            // stopped by the limit in the first batch, in the second and after it; resumed a month later, it decides as
            // it would have then: the start is the crawl's
            for (int limit : List.of(5, 23, 41)) {
                String topic = "limited-" + limit;
                crawl.settings().stopAtNumberOfIterations(limit);
                at(crawl, 2);
                completes(crawl, text(RESTING), topic, "one");
                crawl.settings().stopAtNumberOfIterations(null);
                at(crawl, 32);
                completes(crawl, text(RESTING), topic, "one");
                assertEquals(whole, written(crawl, topic), "limited at " + limit);
            }
        }
    }

    @Test
    void aRecrawlFailsBeforeItSendsAnythingWithoutAnEndedCrawlOfItsName() throws InterruptedException {
        layOutLinked();
        try (EngineCase crawl = crawlCase()) {
            fails(crawl, text(FOLLOWING), "two", "never", "holds no crawl site");

            crawl.settings().stopAtNumberOfIterations(1);
            completes(crawl, text(FOLLOWING), "cut", null);
            crawl.settings().stopAtNumberOfIterations(null);
            fails(crawl, text(FOLLOWING), "two", "cut", "has not ended");

            completes(crawl, text(FOLLOWING).replace("crawl site", "crawl other"), "others", null);
            fails(crawl, text(FOLLOWING), "two", "others", "holds no crawl site");
            assertEquals(List.of(), crawl.messages("two"));

            // a recrawl resumes only with the earlier topic it started with
            completes(crawl, text(FOLLOWING), "one", null);
            completes(crawl, text(FOLLOWING), "also-one", null);
            crawl.settings().stopAtNumberOfIterations(1);
            completes(crawl, text(FOLLOWING), "three", "one");
            crawl.settings().stopAtNumberOfIterations(null);
            fails(crawl, text(FOLLOWING), "three", "also-one", "holds another crawl");
            fails(crawl, text(FOLLOWING), "three", null, "holds another crawl");
        }
    }

    // the earlier crawl's topics copied to others, each record as it is but for the time it says it was asked for
    private static void copy(EngineCase crawl, String from, String to, String requested)
            throws InterruptedException {
        for (Message message : crawl.messages(from)) {
            String crawlRecord = message.text("crawl");
            crawl.store().bufferDocument(to, message.position(), "crawl", crawlRecord.replaceFirst(
                    "\"requested\":\"[^\"]*\"", "\"requested\":\"" + requested + "\"")
                    .getBytes(StandardCharsets.UTF_8), null);
            crawl.store().publish(to, message.position());
        }
        for (Message message : crawl.messages(from + "-pages")) {
            crawl.store().addPaginationDocument(to, message.position(), "mark", message.contents().get("mark"),
                    "commit", message.text("commit").getBytes(StandardCharsets.UTF_8), null);
        }
    }

    @Test
    void anEarlierRecordThatCannotBeReadFailsTheRunBeforeAnythingIsSent() throws InterruptedException {
        site().serve(SITE + "/", tagged("start", "s1"))
                .serve(SITE + "/a", tagged("a", "a1"));
        dated(Map.of("/a", "2026-11-01"));
        try (EngineCase crawl = crawlCase()) {
            at(crawl, 0);
            completes(crawl, text(RESTING), "one", null);
            completes(crawl, text(RESTING), "two", "one");
            copy(crawl, "two", "copied", "2026-12-01T10:00:00Z");
            completes(crawl, text(RESTING), "of-copied", "copied");
            assertEquals(List.of(), asked("/a"), "the copy is read as the crawl it is of");
            copy(crawl, "two", "broken", "last Tuesday");
            fails(crawl, text(RESTING), "of-broken", "broken", "is not an entry of a crawl of rule 1");
            assertEquals(List.of(), crawl.messages("of-broken"));
        }
    }

    private static void fails(EngineCase crawl, String text, String topic, String previous, String why)
            throws InterruptedException {
        Ending ending = crawl(crawl, text, topic, previous);
        assertEquals(WorkerStatus.FAILED, ending.status(), ending.causes()::toString);
        assertTrue(ending.causes().toString().contains(why), ending.causes()::toString);
        assertEquals(List.of(), site().requests(), "nothing is sent");
    }

    @Test
    void aSettingPreviousThatCannotBeIsRefusedWhenTheWorkerIsBuilt() {
        try (EngineCase crawl = crawlCase()) {
            String following = text(FOLLOWING);
            crawl.settings().topic("one").previous("one");
            assertThrows(ParameterException.class, () -> crawl.build(following));
            crawl.settings().previous("not a topic");
            assertThrows(ParameterException.class, () -> crawl.build(following));
            crawl.settings().previous("two");
            assertThrows(ParameterException.class, () -> crawl.build("""
                    specification S "s" {
                      uses api 1
                      topic "list"
                      get list "https://source.test/list" {
                      }
                    }
                    """));
        }
    }

    @Test
    void theRecordOfAnUnchangedEntry() throws InterruptedException {
        site().serve(SITE + "/", tagged("start", "s1"));
        sitemap();
        try (EngineCase crawl = crawlCase()) {
            completes(crawl, text(FROM_SITEMAP), "one", null);
            completes(crawl, text(FROM_SITEMAP), "two", "one");
            String position = CrawlEntry.position(SITE + "/");
            String crawlRecord = crawl.messages("two").getFirst().text("crawl");
            assertTrue(crawlRecord.matches("\\{\"rule\":1,\"url\":\"" + SITE + "/\",\"found\":\"start\",\"depth\":0,"
                    + "\"outcome\":\"unchanged\",\"status\":304,\"kind\":\"html\",\"document\":\\{\"topic\":\"one\","
                    + "\"position\":\"" + position + "\"},\"etag\":\"\\\\\"s1\\\\\"\",\"sha-256\":\"[0-9a-f]{64}\"}"),
                    crawlRecord);
            assertNull(crawl.messages("two").getFirst().contents().get("document"));
        }
    }
}
