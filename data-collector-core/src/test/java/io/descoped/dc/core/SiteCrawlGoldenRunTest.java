package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.core.crawl.CrawlEntry;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.SimulatedSite;
import io.descoped.dc.test.simulator.SimulatedSite.Page;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.stream.StreamSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Golden run of site-crawl-spec.dc, the example of crawl 1, unedited, against a made-up site and its file server
 * (SimulatedSite). The crawl follows the links in the main element of its pages to depth 2. www.example.test has a
 * robots.txt that disallows /private/, asks for a crawl-delay of 0.05 seconds and lists two sitemaps: an index on its
 * own host and the file server's sitemap. The index has a urlset compressed
 * with gzip and an index of its own, whose urlset is at depth 2 and whose index at depth 2 lists a sitemap at depth 3,
 * too deep to read. The text names a plain list of URLs too. files.example.test has no robots.txt.
 *
 * The entries are an HTML start page and pages, a PDF on each host, an XLSX, a text the crawl does not keep, a 404, a
 * 410, a 403, a redirect in the scope and one out of it, a page over the most a body may be, and a page the site
 * answers 2 KB at most; the sitemaps hold an entry the scope leaves out, one robots.txt disallows, ones on another host
 * than their sitemap's, and an entry twice. The links of the pages make cycles (a page links one before it, and
 * itself), one of them twice in one batch (from / and /about), go out of the scope, to a metadata address, under an
 * except, to where robots.txt disallows, to another scheme, with rel=nofollow, past the depth and to the final URL of a
 * redirect fetched before them; /about has a <base>, /quiet says noindex in a robots meta element (its links are
 * followed all the same), and a link outside main is never read. F is 21 entries from the sitemaps, then 3 links of the first batch and
 * 2 of the second: batches of 16, 8 and 2.
 *
 * The same run gives the same stream and the same page topic with 1, 4 and 16 places; a run stopped by the task's
 * limit in a batch (the first, the second, the third), or right after a commit (the first, the second), and resumed,
 * gives them too; and so does a run that the host blocks on a stub of a page (an answer under 1 KB, which the text says
 * is a block), resumed once the block is gone.
 *
 * Run with -Dgolden.update=true to rewrite the golden files after a deliberate change, and read their diff.
 */
@ExtendWith(TestServerExtension.class)
class SiteCrawlGoldenRunTest {

    static final Path GOLDEN = Path.of("src/test/resources/golden/site-crawl");
    static final String WWW = "https://www.example.test";
    static final String FILES = "https://files.example.test";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final ObjectMapper JSON = new ObjectMapper();

    @Inject
    TestServer testServer;

    @BeforeEach
    void layOut() {
        SimulatedSite site = Simulator.site();
        site.reset();
        site.serve(WWW + "/robots.txt", Page.text("""
                        User-agent: *
                        Disallow: /private/
                        Crawl-delay: 0.05

                        Sitemap: https://www.example.test/sitemap-index.xml
                        Sitemap: https://files.example.test/sitemap.xml
                        """))
                .serve(WWW + "/sitemap-index.xml", Page.xml(index("/sitemap-pages.xml.gz", "/sitemap-deep.xml")))
                .serve(WWW + "/sitemap-pages.xml.gz", Page.gzip(urlset(
                        "/", "/about|2026-11-30", "/report.pdf", "/search/q", "/private/secret", "/gone", "/forbidden",
                        "/old", "/away", "/big", "/stub", "/notes.txt", FILES + "/x", "/about")))
                .serve(WWW + "/sitemap-deep.xml", Page.xml(index("/sitemap-more.xml", "/sitemap-deeper.xml")))
                .serve(WWW + "/sitemap-more.xml", Page.xml(urlset("/more/1", "/more/2", "/more/3", "/more/4",
                        "/more/5", "/more/6", "/more/7", "/more/8")))
                .serve(WWW + "/sitemap-deeper.xml", Page.xml(index("/sitemap-deepest.xml")))
                .serve(WWW + "/extra-sitemap.txt", Page.text(WWW + "/extra\n" + WWW + "/about\n"))
                .serve(FILES + "/sitemap.xml", Page.xml(urlset(FILES + "/annual.xlsx", FILES + "/report.pdf",
                        WWW + "/cross")))
                .serve(WWW + "/", page("start", "", """
                        <a href="/about">about</a> <a href="/contact">contact</a> <a href="/#top">top</a>
                        <a href="https://elsewhere.test/x">out</a>
                        <a href="http://169.254.169.254/latest/meta-data/">metadata</a>
                        <a rel="author nofollow" href="/members">members</a> <a href="/search/q2">search</a>
                        <a href="/private/p">private</a> <a href="mailto:info@example.test">mail</a>""",
                        "<a href=\"/nav-only\">nav</a>"))
                .serve(WWW + "/about", page("about", "<base href=\"/docs/\">", """
                        <a href="guide">guide</a> <a href="/contact">contact</a> <a href="/quiet">quiet</a>""",
                        ""))
                .serve(WWW + "/contact", page("contact", "", """
                        <a href="/">home</a> <a href="/contact">here</a> <area href="/team" alt="team">""", ""))
                .serve(WWW + "/docs/guide", page("guide", "", "<a href=\"/about\">about</a>", ""))
                .serve(WWW + "/quiet", page("quiet", "<meta name=\"robots\" content=\"noindex\">",
                        "<a href=\"/quiet-child\">child</a>", ""))
                .serve(WWW + "/quiet-child", html("quiet child"))
                .serve(WWW + "/team", page("team", "", """
                        <a href="/about-us">about us</a> <a href="/team-more">more</a>""", ""))
                .serve(WWW + "/nav-only", html("nav"))
                .serve(WWW + "/members", html("members"))
                .serve(WWW + "/team-more", html("more"))
                .serve(WWW + "/about-us", html("about us"))
                .serve(WWW + "/report.pdf", Page.of("application/pdf", padded("%PDF-1.7\n", 1500)))
                .serve(WWW + "/gone", Page.status(410))
                .serve(WWW + "/forbidden", Page.status(403))
                .serve(WWW + "/old", Page.redirect(301, "/about-us"))
                .serve(WWW + "/away", Page.redirect(302, "https://other.example.test/"))
                .serve(WWW + "/big", Page.of("text/html", padded("<html>", 40_000)))
                .serve(WWW + "/stub", html("stub"))
                .serve(WWW + "/notes.txt", Page.of("text/plain; charset=utf-8", padded("notes", 1200)))
                .serve(WWW + "/extra", html("extra"))
                .serve(FILES + "/annual.xlsx", Page.of(XLSX, padded("PK\u0003\u0004", 600)))
                .serve(FILES + "/report.pdf", Page.of("application/pdf", padded("%PDF-1.4\n", 700)));
        for (int i = 1; i <= 8; i++) {
            site.serve(WWW + "/more/" + i, html("more " + i));
        }
    }

    private static String index(String... paths) {
        StringBuilder xml = new StringBuilder("<sitemapindex xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        for (String path : paths) {
            xml.append("  <sitemap><loc>").append(WWW).append(path).append("</loc></sitemap>\n");
        }
        return xml.append("</sitemapindex>\n").toString();
    }

    // each URL, a path of www or absolute, with |lastmod
    private static String urlset(String... urls) {
        StringBuilder xml = new StringBuilder("<urlset xmlns=\"http://www.sitemaps.org/schemas/sitemap/0.9\">\n");
        for (String written : urls) {
            String[] parts = written.split("\\|");
            xml.append("  <url><loc>").append(parts[0].startsWith("http") ? parts[0] : WWW + parts[0]).append("</loc>");
            if (parts.length > 1) {
                xml.append("<lastmod>").append(parts[1]).append("</lastmod>");
            }
            xml.append("</url>\n");
        }
        return xml.append("</urlset>\n").toString();
    }

    private static Page html(String title) {
        return Page.of("text/html; charset=utf-8", padded("<html><head><title>" + title + "</title></head><body>",
                1200));
    }

    // a page with something in its head, the links in its main, and links outside its main
    private static Page page(String title, String head, String main, String outside) {
        return Page.of("text/html; charset=utf-8", padded("<html><head><title>" + title + "</title>" + head
                + "</head><body><nav>" + outside + "</nav><main>" + main + "</main></body></html>", 1200));
    }

    // a body that starts with a text and is padded with spaces to a length
    private static byte[] padded(String start, int length) {
        byte[] head = start.getBytes(StandardCharsets.UTF_8);
        byte[] body = new byte[Math.max(length, head.length)];
        java.util.Arrays.fill(body, (byte) ' ');
        System.arraycopy(head, 0, body, 0, head.length);
        return body;
    }

    private Map<String, String> configuration(int threads) {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.hostMapping", SimulatedSite.hostMapping(testServer, WWW, FILES));
        configuration.put("data.collector.http.max-body-bytes", "32768");
        configuration.put("data.collector.worker.threads", String.valueOf(threads));
        return configuration;
    }

    private ContentStore store() {
        return ContentStoreInitializer.open("rawdata", configuration(1));
    }

    // one run on a store, which stays open; null for no limit of entries
    private void run(ContentStore store, int threads, Integer limit) {
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(SpecificationSource.example("site-crawl"))
                .configuration(configuration(threads))
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true);
        ExampleSettings.apply(builder, "site-crawl", limit);
        CompiledRun.run(builder.build());
    }

    private static void assertGolden(ContentStore store) throws InterruptedException {
        StreamSnapshot.assertGolden(StreamSnapshot.read(store, "site"), GOLDEN.resolve("stream.txt"));
        StreamSnapshot.assertGolden(StreamSnapshot.read(store, "site-pages"), GOLDEN.resolve("pages.txt"));
    }

    // the URL and the depth of each entry a commit record appended
    private static List<String> appended(JsonNode commit) {
        List<String> appended = new ArrayList<>();
        commit.get("appended").forEach(entry -> appended.add(entry.get("url").asText().replace(WWW, "") + " "
                + entry.get("depth").asInt()));
        return appended;
    }

    private static List<JsonNode> contents(ContentStore store, String topic, String key) throws InterruptedException {
        List<JsonNode> contents = new ArrayList<>();
        try (ContentStreamConsumer consumer = store.contentStream().consumer(topic)) {
            ContentStreamBuffer buffer;
            while ((buffer = consumer.receive(1, TimeUnit.SECONDS)) != null) {
                try {
                    contents.add(JSON.readTree(buffer.get(key)));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }
        return contents;
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4, 16})
    void siteCrawl(int threads) throws Exception {
        try (ContentStore store = store()) {
            run(store, threads, null);
            assertGolden(store);
            List<String> records = contents(store, "site", "crawl").stream()
                    .map(crawlRecord -> crawlRecord.get("url").asText() + " " + crawlRecord.get("outcome").asText()
                            + (crawlRecord.has("code") ? " " + crawlRecord.get("code").asText() : "")).toList();
            assertEquals(List.of(
                    WWW + "/ stored", WWW + "/about stored", WWW + "/report.pdf stored", WWW + "/gone gone",
                    WWW + "/forbidden refused", WWW + "/old stored", WWW + "/away redirect crawl.left-scope",
                    WWW + "/big too-large response.too-large", WWW + "/stub stored", WWW + "/notes.txt not-kept",
                    WWW + "/more/1 stored", WWW + "/more/2 stored", WWW + "/more/3 stored", WWW + "/more/4 stored",
                    WWW + "/more/5 stored", WWW + "/more/6 stored", WWW + "/more/7 stored", WWW + "/more/8 stored",
                    FILES + "/annual.xlsx stored", FILES + "/report.pdf stored", WWW + "/extra stored",
                    WWW + "/contact stored", WWW + "/docs/guide stored", WWW + "/quiet noindex",
                    WWW + "/team stored", WWW + "/quiet-child stored"), records);
            Map<String, List<String>> links = new LinkedHashMap<>();
            for (JsonNode crawlRecord : contents(store, "site", "crawl")) {
                if (crawlRecord.has("links")) {
                    List<String> fates = new ArrayList<>();
                    crawlRecord.get("links").get("listed").forEach(link -> fates.add((link.has("url")
                            ? link.get("url").asText().replace(WWW, "") + " " : "") + link.get("fate").asText()));
                    links.put(crawlRecord.get("url").asText().replace(WWW, "") + " "
                            + crawlRecord.get("depth").asInt(), fates);
                }
            }
            assertEquals(List.of("/about seen", "/contact followed", "/ seen", "https://elsewhere.test/x out-of-scope",
                    "http://169.254.169.254/latest/meta-data/ out-of-scope", "/members nofollow",
                    "/search/q2 excepted", "/private/p disallowed", "not-a-url"), links.get("/ 0"));
            assertEquals(List.of("/docs/guide followed", "/contact seen", "/quiet followed"), links.get("/about 0"));
            assertEquals(List.of("/ seen", "/contact seen", "/team followed"), links.get("/contact 1"));
            assertEquals(List.of("/about seen"), links.get("/docs/guide 1"));
            assertEquals(List.of("/quiet-child followed"), links.get("/quiet 1"));
            assertEquals(List.of("/about-us seen", "/team-more too-deep"), links.get("/team 2"));
            assertEquals(List.of(), links.get("/quiet-child 2"));
            assertEquals(List.of(), links.get("/old 0"), "the page /old redirects to");
            List<JsonNode> commits = contents(store, "site-pages", "commit");
            assertEquals(4, commits.size(), "the seeding and three batches");
            assertEquals(List.of("/contact 1", "/docs/guide 1", "/quiet 1"), appended(commits.get(1)));
            assertEquals(List.of("/team 2", "/quiet-child 2"), appended(commits.get(2)));
            assertEquals(List.of(), appended(commits.get(3)));
            assertTrue(commits.get(3).get("ended").asBoolean());
            assertEquals("[\"" + CrawlEntry.position(WWW + "/about-us") + "\"]", commits.get(1).get("seen")
                    .toString(), "the final URL of /old's redirect is seen at the first batch's commit");
            List<String> sitemaps = new ArrayList<>();
            commits.getFirst().get("sitemaps").forEach(report -> sitemaps.add(report.get("url").asText()
                    .replace(WWW, "") + " " + report.get("depth").asInt() + " " + report.get("outcome").asText()));
            assertEquals(List.of("/sitemap-index.xml 0 read", "/sitemap-pages.xml.gz 1 read",
                    "/sitemap-deep.xml 1 read", "/sitemap-more.xml 2 read", "/sitemap-deeper.xml 2 read",
                    "/sitemap-deepest.xml 3 too-deep", FILES + "/sitemap.xml 0 read", "/extra-sitemap.txt 0 read"),
                    sitemaps);
            List<String> requests = Simulator.site().requests();
            assertEquals(List.of("GET " + WWW + "/robots.txt", "GET " + FILES + "/robots.txt"), requests.subList(0, 2),
                    "robots.txt of each origin first, in the scope's order");
            for (String never : List.of("/private/secret", "/search/q", "/sitemap-deepest.xml", "/cross", "/x",
                    "/nav-only", "/members", "/search/q2", "/private/p", "/team-more")) {
                assertFalse(requests.stream().anyMatch(line -> line.endsWith(never)), never);
            }
            assertFalse(requests.stream().anyMatch(line -> line.contains("other.example.test")
                    || line.contains("elsewhere") || line.contains("169.254")), "out of the scope");
            assertEquals(1, requests.stream().filter(line -> line.equals("GET " + WWW + "/about")).count(),
                    "an entry twice in the sitemaps is fetched once");
            for (String once : List.of("/", "/contact", "/about-us")) {
                assertEquals(1, requests.stream().filter(line -> line.equals("GET " + WWW + once)).count(),
                        "a page linked again, or redirected to, is fetched once: " + once);
            }
        }
    }

    // stopped by the task's limit in the first batch (8), right after its commit (16), in the second (18), right after
    // its commit (24), and in the third (25)
    @ParameterizedTest
    @ValueSource(ints = {8, 16, 18, 24, 25})
    void siteCrawlStoppedAndResumed(int limit) throws Exception {
        try (ContentStore store = store()) {
            run(store, 4, limit);
            assertEquals(limit, contents(store, "site", "crawl").size());
            run(store, 4, null);
            assertGolden(store);
        }
    }

    // the host answers a stub of a page once: under 1 KB, which the text says is a block. The run fails at the stub,
    // nothing of it written; a run after the block resumes and collects what a run that was never blocked collects
    @Test
    void siteCrawlBlockedOnAStubAndResumed() throws Exception {
        Simulator.site().serve(WWW + "/stub", Page.html("<html>stub</html>"), html("stub"));
        try (ContentStore store = store()) {
            RuntimeException blocked = assertThrows(RuntimeException.class, () -> run(store, 4, null));
            assertTrue(blocked.toString().contains("block") || String.valueOf(blocked.getCause()).contains("block"),
                    blocked::toString);
            List<JsonNode> written = contents(store, "site", "crawl");
            assertTrue(written.size() <= 8, "nothing at or after the stub");
            run(store, 4, null);
            assertGolden(store);
        }
    }
}
