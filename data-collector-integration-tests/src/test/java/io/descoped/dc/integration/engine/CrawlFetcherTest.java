package io.descoped.dc.integration.engine;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.testkit.Probed;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.test.fetch.ScriptedFetcher;
import io.descoped.dc.testkit.simulator.SimulatedSite;
import io.descoped.dc.testkit.simulator.SimulatedSite.Page;
import io.descoped.dc.test.source.Sites;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A crawl that names a fetcher ({@code fetch with}) sends each entry's {@code HEAD} through {@code http} first: an
 * answer of HTML, or a {@code 405} or a {@code 501} (a site without {@code HEAD}), is fetched through the fetcher, and
 * any other document through {@code http}, as a browser renders pages and nothing else. The test fetcher
 * {@code scripted 1} stands for the browser: it gives every page it is asked for the same HTML, whose links the crawl
 * follows, so the links read are the fetcher's document's, not the site's. A crawl with a login and a fetcher is
 * refused before the run. A dry run of such a crawl asks no {@code HEAD} and calls no fetcher: the saved response
 * answers the entry. In a recrawl an HTML page is rendered again and compared by its bytes; the {@code HEAD} of another
 * document asks with the conditions, and a {@code 304} ends it.
 */
class CrawlFetcherTest {

    static final String SITE = "https://www.site.test";
    static final String RENDERED = "<html><body><a href=\"/a\">a</a> <a href=\"/doc.pdf\">doc</a>"
            + " <a href=\"/legacy\">legacy</a></body></html>";

    static final String SPECIFICATION = """
            specification S "s" {
              uses api 1, crawl 1, scripted 1
              topic "site"
              source "https://www.site.test"
              crawl site "/" {
                fetch with scripted(status = '200', contentType = 'text/html', body = '%s')
                within "/"
                follow links to depth 1
              }
            }
            """.formatted(RENDERED);

    // the site, on a host of the test's own, closed after it
    final SimulatedSite site = new SimulatedSite();
    @AutoClose
    final SourceHost siteHost = Sites.serve(site);

    @Test
    @Timeout(60)
    void thatTheHtmlOfACrawlIsFetchedThroughItsFetcherAndTheRestThroughHttp() throws Exception {
        byte[] pdf = "%PDF-1.7\n".getBytes(StandardCharsets.UTF_8);
        site.page(SITE + "/robots.txt", Page.status(404))
                .page(SITE + "/", Page.html("<html><body>the site's own page, without links</body></html>"))
                .page(SITE + "/a", Page.html("<html><body>a</body></html>"))
                .page(SITE + "/doc.pdf", Page.of("application/pdf", pdf))
                .page(SITE + "/legacy", Page.status(405));
        String journal = UUID.randomUUID().toString();
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.host-mapping", Sites.mapping(siteHost, SITE));
        configuration.put("data.collector.limits.crawl-default.spacing", "PT0S");
        configuration.put(ScriptedFetcher.JOURNAL_KEY, journal);
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(SpecificationCase.read(SPECIFICATION))
                    .configuration(configuration)
                    .contentStore(store)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();

            List<String> fetched = new ArrayList<>();
            for (String line : StreamSnapshot.read(store, "site").lines().toList()) {
                if (line.startsWith("  manifest ")) {
                    JsonNode manifest = FetchersTest.JSON.readTree(line.substring("  manifest ".length()));
                    if (manifest.get("metadata").get("content-key").asText().equals("document")) {
                        fetched.add(manifest.get("metadata").get("url").asText().replace(SITE, "") + " "
                                + (manifest.has("fetch-info") ? manifest.get("fetch-info").get("fetcher").asText()
                                : "http"));
                    }
                }
            }
            assertEquals(List.of("/ scripted", "/a scripted", "/doc.pdf http", "/legacy scripted"),
                    fetched.stream().sorted().toList(), "the links of the fetcher's page, each through its fetcher");
        }
        List<String> requests = site.requests();
        assertEquals(List.of("GET " + SITE + "/doc.pdf", "GET " + SITE + "/robots.txt", "HEAD " + SITE + "/",
                        "HEAD " + SITE + "/a", "HEAD " + SITE + "/doc.pdf", "HEAD " + SITE + "/legacy"),
                requests.stream().sorted().toList(), "an HTML page is asked for its HEAD only");
        assertEquals(List.of(SITE + "/", SITE + "/a", SITE + "/legacy"), ScriptedFetcher.journal(journal).calls()
                .stream().map(ScriptedFetcher.Call::url).sorted().toList());
    }

    // a probe of a crawl with a fetcher: robots.txt, the HEAD, then the page through the fetcher, as a run fetches it
    @Test
    @Timeout(60)
    void thatAProbeFetchesThePageThroughTheFetcherOfTheCrawl() {
        SimulatedSite rendered = new SimulatedSite();
        rendered.page(SITE + "/robots.txt", Page.status(404))
                .page(SITE + "/", Page.html("<html><body>the site's own page, without links</body></html>"));
        try (SpecificationCase probing = SpecificationCase.open().serve(rendered)
                .configure("data.collector.limits.crawl-default.spacing", "PT0S")) {
            Probed probed = probing.probe(SPECIFICATION, "site");

            assertEquals(RENDERED, probed.text(), probed::failure);
        }
        assertEquals(List.of("GET " + SITE + "/robots.txt", "HEAD " + SITE + "/"), rendered.requests());
    }

    // a crawl of the site's start page alone through the scripted fetcher with the options, robots.txt disallowing
    // /private; each record of the stream as JSON, and the fetcher's calls
    private record Crawled(List<JsonNode> records, List<String> calls) {
    }

    private Crawled crawl(String options) throws Exception {
        site.page(SITE + "/robots.txt", Page.text("User-agent: *\nDisallow: /private\n"))
                .page(SITE + "/", Page.html("<html><body>start</body></html>"));
        String journal = UUID.randomUUID().toString();
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.host-mapping", Sites.mapping(siteHost, SITE));
        configuration.put("data.collector.limits.crawl-default.spacing", "PT0S");
        configuration.put(ScriptedFetcher.JOURNAL_KEY, journal);
        String text = """
                specification S "s" {
                  uses api 1, crawl 1, scripted 1
                  topic "site"
                  source "https://www.site.test"
                  crawl site "/" {
                    fetch with scripted(%s)
                    within "/"
                    follow links to depth 1
                  }
                }
                """.formatted(options);
        List<JsonNode> records = new ArrayList<>();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(SpecificationCase.read(text))
                    .configuration(configuration)
                    .contentStore(store)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build()
                    .run();
            store.read("site", store.lastPosition("site"), (position, contents) -> {
                try {
                    records.add(FetchersTest.JSON.readTree(contents.apply("crawl")));
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
        }
        return new Crawled(records, ScriptedFetcher.journal(journal).calls().stream().map(ScriptedFetcher.Call::url)
                .toList());
    }

    private static String outcome(JsonNode json) {
        return json.get("outcome").asText() + (json.has("code") ? " " + json.get("code").asText() : "");
    }

    // a fetcher that says it ended at another URL than the entry's is held to what a redirect's hop is, in its order:
    // in the scope, then where robots.txt allows the crawl (then an address dc reaches, FetchersTest); the entry is a
    // redirect dc does not follow, and its document is not stored
    @Test
    @Timeout(60)
    void thatAFetchThatEndsAtAnotherUrlIsHeldAsARedirectsHopIs() throws Exception {
        String html = "status = '200', contentType = 'text/html', body = '<html><body>page</body></html>'";
        Crawled outside = crawl(html + ", endsAt = 'https://elsewhere.test/page'");
        assertEquals(List.of("redirect crawl.left-scope"), outside.records().stream().map(CrawlFetcherTest::outcome)
                .toList());
        Crawled disallowed = crawl(html + ", endsAt = 'https://www.site.test/private/page'");
        assertEquals(List.of("redirect crawl.disallowed"), disallowed.records().stream()
                .map(CrawlFetcherTest::outcome).toList());
        assertEquals(List.of(SITE + "/"), disallowed.calls(), "a fetch refused so is not tried again");
        Crawled metadata = crawl(html + ", endsAt = 'http://169.254.169.254/latest/meta-data'");
        assertEquals(List.of("redirect crawl.left-scope"), metadata.records().stream().map(CrawlFetcherTest::outcome)
                .toList(), "the scope is checked first, as for a redirect's hop");
        Crawled within = crawl(html + ", endsAt = 'https://www.site.test/moved'");
        assertEquals(List.of("stored"), within.records().stream().map(CrawlFetcherTest::outcome).toList(),
                "a fetch that ends in the scope where robots.txt allows it is stored");
    }

    // a fetcher that stops at the most of a body fails the entry as http's body over the most does: too-large, with
    // no other attempt
    @Test
    @Timeout(60)
    void thatAFetcherOverTheMostOfABodyIsTooLargeAndNotTriedAgain() throws Exception {
        Crawled crawled = crawl("status = '200', tooLarge = true");
        assertEquals(List.of("too-large response.too-large"), crawled.records().stream()
                .map(CrawlFetcherTest::outcome).toList());
        assertEquals(List.of(SITE + "/"), crawled.calls(), "one attempt");
    }

    // a recrawl of such a crawl: a page the fetcher renders is asked without conditions, though the site and the fetcher
    // gave an ETag, rendered again and compared by its bytes; the HEAD of a PDF carries them, and its 304 ends it
    @Test
    @Timeout(60)
    void thatARecrawlRendersItsPagesAgainAndAsksForTheRestWithConditions() throws Exception {
        byte[] pdf = "%PDF-1.7\n".getBytes(StandardCharsets.UTF_8);
        site.page(SITE + "/robots.txt", Page.status(404))
                .page(SITE + "/", Page.html("<html><body>start</body></html>").with("ETag", "\"s1\""))
                .page(SITE + "/a", Page.html("<html><body>a</body></html>"))
                .page(SITE + "/doc.pdf", Page.of("application/pdf", pdf).with("ETag", "\"d1\""))
                .page(SITE + "/legacy", Page.status(405));
        String journal = UUID.randomUUID().toString();
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.host-mapping", Sites.mapping(siteHost, SITE));
        configuration.put("data.collector.limits.crawl-default.spacing", "PT0S");
        configuration.put(ScriptedFetcher.JOURNAL_KEY, journal);
        List<String> entries = new ArrayList<>();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            for (String topic : List.of("site", "again")) {
                site.forgetRequests();
                Worker.newBuilder()
                        // the fetcher gives the site's ETag of the start page, as a browser gives its source's
                        .specification(SpecificationCase.read(
                                SPECIFICATION.replace("status = '200',", "status = '200', etag = '\"s1\"',")))
                        .configuration(configuration)
                        .contentStore(store)
                        .topic(topic)
                        .previous(topic.equals("again") ? "site" : null)
                        .keepContentStoreOpenOnWorkerCompletion(true)
                        .build()
                        .run();
            }
            store.read("again", store.lastPosition("again"), (position, contents) -> {
                try {
                    JsonNode json = FetchersTest.JSON.readTree(contents.apply("crawl"));
                    entries.add(json.get("url").asText().replace(SITE, "") + " " + outcome(json) + " "
                            + json.get("status").asInt() + (contents.apply("document") == null ? "" : " +document"));
                } catch (java.io.IOException e) {
                    throw new java.io.UncheckedIOException(e);
                }
            });
        }
        assertEquals(List.of("/ unchanged 200", "/a unchanged 200", "/doc.pdf unchanged 304",
                "/legacy unchanged 200"), entries.stream().sorted().toList(),
                "the links of the page rendered again are followed");
        assertEquals(List.of("HEAD " + SITE + "/ null", "HEAD " + SITE + "/a null",
                "HEAD " + SITE + "/doc.pdf \"d1\"", "HEAD " + SITE + "/legacy null"), site.received().stream()
                .filter(request -> !request.url().endsWith("/robots.txt"))
                .map(request -> request.line() + " " + request.header("If-None-Match")).sorted().toList());
        assertEquals(List.of(SITE + "/", SITE + "/", SITE + "/a", SITE + "/a", SITE + "/legacy", SITE + "/legacy"),
                ScriptedFetcher.journal(journal).calls().stream().map(ScriptedFetcher.Call::url).sorted().toList(),
                "each crawl renders each page");
    }

    // a dry run calls no fetcher and has one saved response: it answers the entry itself, so no HEAD is asked first
    @Test
    void thatADryRunOfSuchACrawlAnswersTheEntryWithTheSavedResponse() {
        String journal = UUID.randomUUID().toString();
        DryRun.Result result = DryRun.run(SpecificationCase.read(SPECIFICATION), "site",
                new DryRun.SavedResponse(200, Map.of("Content-Type", List.of("text/html")),
                        RENDERED.getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(),
                Map.of(ScriptedFetcher.JOURNAL_KEY, journal));
        assertNull(result.failure(), result::failure);
        assertEquals("stored", result.crawl().outcome());
        assertEquals(3, result.crawl().links());
        assertEquals("GET", result.request().method(), "the one request answered is the entry's, no HEAD");
        assertEquals(SITE + "/", result.request().url());
        assertEquals(List.of("crawl", "document"), result.items().getFirst().stored().stream()
                .map(DryRun.Stored::key).toList());
        assertEquals(0, ScriptedFetcher.journal(journal).opens(), "a dry run opens no fetcher");
        assertEquals(List.of(), ScriptedFetcher.journal(journal).calls(), "a dry run calls no fetcher");
    }

    @Test
    void thatACrawlWithALoginAndAFetcherIsRefusedBeforeTheRun() {
        String withLogin = """
                specification S "s" {
                  uses api 1, auth 1, crawl 1, jq 1, scripted 1
                  topic "site"
                  source "https://www.site.test"
                  auth site {
                    post "https://www.site.test/token" {
                      next token = jq '.token'
                    }
                    header Authorization = "Bearer ${token}"
                  }
                  crawl site "/" {
                    auth site
                    fetch with scripted(status = '200')
                    within "/"
                    follow links to depth 1
                  }
                }
                """;
        assertEquals(List.of(), codes(SPECIFICATION), "the crawl through a fetcher alone is valid");
        assertEquals(List.of("fetch.credentials"), codes(withLogin));
    }

    private static List<String> codes(String text) {
        return SpecificationCheck.of(SpecificationCase.read(text)).diagnostics().stream()
                .map(Diagnostic::code).toList();
    }
}
