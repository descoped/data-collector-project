package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.core.crawl.CrawlEntry;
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
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs of a crawl that follows links ({@code follow links}), each from the text of a specification, against a site the
 * test lays out ({@link SimulatedSite}): the fates of a page's links in its record, what the frontier appends at each
 * commit, the directives of a page (robots meta elements and {@code X-Robots-Tag}) and the override that lifts them,
 * the bounds of a page and of F, and the requests the site got. The golden run of a crawl with links, its resumes
 * among them, is {@code SiteCrawlGoldenRunTest}.
 */
@ExtendWith(TestServerExtension.class)
class CrawlLinksTest {

    static final String SITE = CrawlRunTest.SITE;

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        Simulator.site().reset();
    }

    private EngineCase crawlCase() {
        EngineCase crawl = EngineCase.of(testServer);
        crawl.settings().mapping(SimulatedSite.hostMapping(testServer, SITE, CrawlRunTest.FILES));
        crawl.configure("data.collector.limits.crawl-default.spacing", "PT0S");
        crawl.configure("data.collector.limits.crawl-default.at-once", "8");
        return crawl;
    }

    private static SimulatedSite site() {
        return Simulator.site();
    }

    // a crawl of the site that may read css, its lines in the block
    private static String text(String lines) {
        return CrawlRunTest.text(lines).replace("uses api 1, crawl 1", "uses api 1, crawl 1, css 1");
    }

    private static Page html(String body) {
        return Page.html("<html><head><title>t</title></head><body>" + body + "</body></html>");
    }

    private static String links(String... paths) {
        return Stream.of(paths).map(path -> "<a href=\"" + path + "\">" + path + "</a>")
                .collect(Collectors.joining(" "));
    }

    // the record of each message by its path, read once a case: each read of the stream waits a second at its end
    private final Map<EngineCase, Map<String, JsonNode>> records = new IdentityHashMap<>();

    private JsonNode recordOf(EngineCase crawl, String path) throws InterruptedException {
        Map<String, JsonNode> read = records.get(crawl);
        if (read == null) {
            read = new LinkedHashMap<>();
            for (Message message : crawl.messages("site")) {
                JsonNode crawlRecord = CrawlRunTest.json(message.text("crawl"));
                read.put(crawlRecord.get("url").asText().replace(SITE, ""), crawlRecord);
            }
            records.put(crawl, read);
        }
        return read.get(path);
    }

    // the links of a record: each its path (or its URL off the site) and its fate
    private static List<String> fates(JsonNode crawlRecord) {
        List<String> fates = new ArrayList<>();
        crawlRecord.get("links").get("listed").forEach(link -> fates.add((link.has("url")
                ? link.get("url").asText().replace(SITE, "") + " " : "") + link.get("fate").asText()));
        return fates;
    }

    @Test
    void aCrawlWithoutSitemapsFollowsTheLinksOfItsPagesToItsDepth() throws InterruptedException {
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/", html(links("/a", "/b", "/a", "/") + " <area href=\"/c\">"))
                .serve(SITE + "/a", html(links("/d", "/b")))
                .serve(SITE + "/b", html(links("/e")))
                .serve(SITE + "/c", Page.of("application/pdf", "%PDF-1.7\n".getBytes(StandardCharsets.UTF_8)))
                .serve(SITE + "/d", html(links("/f")))
                .serve(SITE + "/e", html(""));
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    follow links to depth 2"""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/ stored +document", "/a stored +document", "/b stored +document",
                    "/c stored +document", "/d stored +document", "/e stored +document"),
                    CrawlRunTest.stream(crawl));
            assertEquals(List.of("/a followed", "/b followed", "/a seen", "/ seen", "/c followed"),
                    fates(recordOf(crawl, "/")));
            assertEquals(List.of("/d followed", "/b seen"), fates(recordOf(crawl, "/a")));
            assertEquals(List.of("/f too-deep"), fates(recordOf(crawl, "/d")));
            assertNull(recordOf(crawl, "/c").get("links"), "a PDF's links are not read");
            JsonNode d = recordOf(crawl, "/d");
            assertEquals("link", d.get("found").asText());
            assertEquals(2, d.get("depth").asInt());
            assertEquals(CrawlEntry.position(SITE + "/a"), d.get("from").asText(),
                    "a link's record names the page it is from");
            List<JsonNode> commits = CrawlRunTest.commits(crawl);
            assertEquals(4, commits.size(), "the seeding, then a batch for each depth");
            assertEquals(3, commits.get(1).get("appended").size());
            assertEquals(2, commits.get(2).get("appended").size());
            assertTrue(commits.get(3).get("ended").asBoolean());
            assertFalse(site().requests().contains("GET " + SITE + "/f"));
        }
    }

    @Test
    void theLinksOfARegionAreTheOnlyLinksRead() throws InterruptedException {
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/", html("<nav>" + links("/menu") + "</nav><main>" + links("/a") + "</main><aside>"
                        + links("/side") + "</aside><main>" + links("/b") + "</main>"))
                .serve(SITE + "/a", html("<main></main>"))
                .serve(SITE + "/b", html("nothing to match"));
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    follow links in css 'main' to depth 3"""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/a followed", "/b followed"), fates(recordOf(crawl, "/")));
            assertEquals(0, recordOf(crawl, "/b").get("links").get("total").asInt(), "no region, no links");
            assertFalse(site().requests().contains("GET " + SITE + "/menu"));
            assertFalse(site().requests().contains("GET " + SITE + "/side"));
        }
    }

    // noindex stores no document and reads the links; nofollow follows none; the X-Robots-Tag of any kind of document,
    // for every agent or for data-collector, and never for another agent
    @Test
    void aPagesDirectivesHold() throws InterruptedException {
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/", html(links("/quiet", "/closed", "/doc.pdf", "/tagged", "/theirs", "/rel")))
                .serve(SITE + "/quiet", Page.html("<html><head><meta name=\"ROBOTS\" content=\"noindex\"></head>"
                        + "<body>" + links("/q1") + "</body></html>"))
                .serve(SITE + "/closed", Page.html("<html><head><meta name=\"data-collector\" content=\"none\">"
                        + "</head><body>" + links("/c1") + "</body></html>"))
                .serve(SITE + "/doc.pdf", Page.of("application/pdf", "%PDF-1.7\n".getBytes(StandardCharsets.UTF_8))
                        .with("X-Robots-Tag", "noindex"))
                .serve(SITE + "/tagged", html(links("/t1")).with("X-Robots-Tag", "data-collector: nofollow"))
                .serve(SITE + "/theirs", html(links("/o1")).with("X-Robots-Tag", "otherbot: noindex, nofollow"))
                .serve(SITE + "/rel", html("<a rel=\"nofollow\" href=\"/r1\">r1</a>"))
                .serve(SITE + "/q1", html(""))
                .serve(SITE + "/o1", html(""));
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    follow links to depth 2"""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/ stored +document", "/quiet noindex", "/closed noindex", "/doc.pdf noindex",
                    "/tagged stored +document", "/theirs stored +document", "/rel stored +document",
                    "/q1 stored +document", "/o1 stored +document"), CrawlRunTest.stream(crawl));
            assertEquals(List.of("/q1 followed"), fates(recordOf(crawl, "/quiet")), "noindex reads the links");
            assertEquals(List.of("/c1 nofollow"), fates(recordOf(crawl, "/closed")));
            assertEquals(List.of("/t1 nofollow"), fates(recordOf(crawl, "/tagged")));
            assertEquals(List.of("/r1 nofollow"), fates(recordOf(crawl, "/rel")));
            assertNull(recordOf(crawl, "/quiet").get("robots"));
            for (String never : List.of("/c1", "/t1", "/r1")) {
                assertFalse(site().requests().contains("GET " + SITE + never), never);
            }
        }
    }

    // the override, on a host the operator lists, lifts noindex and nofollow on its prefix, a link's too, and says so
    @Test
    void theOverrideLiftsAPagesDirectives() throws InterruptedException {
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/", html(links("/own/page", "/public/page")))
                .serve(SITE + "/own/page", Page.html("<html><head><meta name=\"robots\" content=\"noindex,"
                        + " nofollow\"></head><body>" + links("/own/next") + " <a rel=\"nofollow\" href=\"/own/rel\">"
                        + "r</a></body></html>").with("X-Robots-Tag", "none"))
                .serve(SITE + "/public/page", Page.html("<html><head><meta name=\"robots\" content=\"noindex,"
                        + " nofollow\"></head><body>" + links("/public/next") + "</body></html>"))
                .serve(SITE + "/own/next", html(""))
                .serve(SITE + "/own/rel", html(""));
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.crawl.robots-override-hosts", "www.site.test");
            Ending ending = crawl.run(text("""
                    within "/"
                    follow links to depth 2
                    robots allow "/own/\""""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/ stored +document", "/own/page stored +document", "/public/page noindex",
                    "/own/next stored +document", "/own/rel stored +document"), CrawlRunTest.stream(crawl));
            JsonNode own = recordOf(crawl, "/own/page");
            assertEquals("overridden", own.get("robots").asText());
            assertEquals(List.of("/own/next followed", "/own/rel followed"), fates(own));
            assertEquals(List.of("/public/next nofollow"), fates(recordOf(crawl, "/public/page")));
            assertNull(recordOf(crawl, "/").get("robots"), "a page without directives says nothing");
        }
    }

    // a page appends at most 1 024 new entries and lists at most 4 096 links; F appends none past its most
    @Test
    void aPageAndTheFrontierAreBounded() throws InterruptedException {
        List<String> many = IntStream.range(0, 4100).mapToObj(i -> "/m" + i).toList();
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/", html(links(many.toArray(String[]::new))));
        try (EngineCase crawl = crawlCase()) {
            crawl.configure("data.collector.crawl.max-pages", "5000");
            Ending ending = crawl.run(text("""
                    within "/"
                    follow links to depth 1
                    pages at most 5000"""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            JsonNode start = recordOf(crawl, "/");
            assertEquals(4100, start.get("links").get("total").asInt());
            List<String> fates = fates(start);
            assertEquals(4096, fates.size());
            assertEquals(1024, fates.stream().filter(fate -> fate.endsWith(" followed")).count());
            assertEquals("/m1024 cut", fates.get(1024));
            assertEquals(1025, crawl.messages("site").size());
        }
        site().reset();
        site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/", html(links("/a", "/b", "/c")))
                .serve(SITE + "/a", html(links("/d")));
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    follow links to depth 3
                    pages at most 2"""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/a followed", "/b cut", "/c cut"), fates(recordOf(crawl, "/")));
            assertEquals(List.of("/d cut"), fates(recordOf(crawl, "/a")));
            assertEquals(List.of("GET " + SITE + "/robots.txt", "GET " + SITE + "/", "GET " + SITE + "/a"),
                    site().requests());
        }
    }

    // a linked entry is fetched as any entry is: each hop of its redirects in the scope and where robots.txt allows it;
    // the final URL of a redirect is seen at its batch's commit, so a later link to it is not fetched again
    @Test
    void aLinkedEntrysRedirectsAreCheckedAndItsFinalUrlIsSeen() throws InterruptedException {
        site().serve(SITE + "/robots.txt", Page.text("User-agent: *\nDisallow: /private/\n"))
                .serve(SITE + "/", html(links("/hop", "/moved")))
                .serve(SITE + "/hop", Page.redirect(302, "/private/z"))
                .serve(SITE + "/moved", Page.redirect(301, "/landing"))
                .serve(SITE + "/landing", html(links("/later")))
                .serve(SITE + "/later", html(links("/landing")));
        try (EngineCase crawl = crawlCase()) {
            Ending ending = crawl.run(text("""
                    within "/"
                    follow links to depth 3"""));
            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("/ stored +document", "/hop redirect crawl.disallowed", "/moved stored +document",
                    "/later stored +document"), CrawlRunTest.stream(crawl));
            assertEquals(List.of("/later followed"), fates(recordOf(crawl, "/moved")), "the base is the final URL");
            assertEquals(List.of("/landing seen"), fates(recordOf(crawl, "/later")));
            assertFalse(site().requests().contains("GET " + SITE + "/private/z"));
            assertEquals(1, site().requests().stream().filter(line -> line.equals("GET " + SITE + "/landing"))
                    .count());
            JsonNode commit = CrawlRunTest.commits(crawl).get(2);
            assertEquals("[\"" + CrawlEntry.position(SITE + "/landing") + "\"]",
                    commit.get("seen").toString());
        }
    }
}
