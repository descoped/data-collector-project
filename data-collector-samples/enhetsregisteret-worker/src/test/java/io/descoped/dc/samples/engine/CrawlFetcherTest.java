package io.descoped.dc.samples.engine;

import com.fasterxml.jackson.databind.JsonNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.test.fetch.ScriptedFetcher;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.SimulatedSite;
import io.descoped.dc.test.simulator.SimulatedSite.Page;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.test.stream.StreamSnapshot;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * A crawl that names a fetcher ({@code fetch with}) sends each entry's {@code HEAD} through {@code http} first: an
 * answer of HTML, or a {@code 405} or a {@code 501} (a site without {@code HEAD}), is fetched through the fetcher, and
 * any other document through {@code http}, as a browser renders pages and nothing else. The test fetcher
 * {@code scripted 1} stands for the browser: it gives every page it is asked for the same HTML, whose links the crawl
 * follows, so the links read are the fetcher's document's, not the site's. A crawl with a login and a fetcher is
 * refused before the run.
 */
@ExtendWith(TestServerExtension.class)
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

    @Inject
    TestServer testServer;

    @BeforeEach
    void reset() {
        Simulator.site().reset();
    }

    @Test
    @Timeout(60)
    void thatTheHtmlOfACrawlIsFetchedThroughItsFetcherAndTheRestThroughHttp() throws Exception {
        byte[] pdf = "%PDF-1.7\n".getBytes(StandardCharsets.UTF_8);
        Simulator.site().serve(SITE + "/robots.txt", Page.status(404))
                .serve(SITE + "/", Page.html("<html><body>the site's own page, without links</body></html>"))
                .serve(SITE + "/a", Page.html("<html><body>a</body></html>"))
                .serve(SITE + "/doc.pdf", Page.of("application/pdf", pdf))
                .serve(SITE + "/legacy", Page.status(405));
        String journal = UUID.randomUUID().toString();
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.hostMapping", SimulatedSite.hostMapping(testServer, SITE));
        configuration.put("data.collector.limits.crawl-default.spacing", "PT0S");
        configuration.put(ScriptedFetcher.JOURNAL_KEY, journal);
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            Worker.newBuilder()
                    .specification(ExampleSpecifications.read("crawl.dc", SPECIFICATION))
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
        List<String> requests = Simulator.site().requests();
        assertEquals(List.of("GET " + SITE + "/doc.pdf", "GET " + SITE + "/robots.txt", "HEAD " + SITE + "/",
                        "HEAD " + SITE + "/a", "HEAD " + SITE + "/doc.pdf", "HEAD " + SITE + "/legacy"),
                requests.stream().sorted().toList(), "an HTML page is asked for its HEAD only");
        assertEquals(List.of(SITE + "/", SITE + "/a", SITE + "/legacy"), ScriptedFetcher.journal(journal).calls()
                .stream().map(ScriptedFetcher.Call::url).sorted().toList());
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
        return SpecificationCheck.of(ExampleSpecifications.read("crawl.dc", text)).diagnostics().stream()
                .map(Diagnostic::code).toList();
    }
}
