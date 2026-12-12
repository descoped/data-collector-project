package io.descoped.dc.testkit.simulator;

import io.descoped.dc.testkit.simulator.SimulatedSite.Page;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * A site answers each URL with its answers in order, the last again; a URL it was given nothing 404; a page with a
 * validator 304 to a request that has it; it answers for the origins of its URLs, and reads the origin of a request
 * from its host, or from the first element of its path.
 */
class SimulatedSiteTest {

    static HttpResponse<byte[]> get(HttpClient client, String url, String... headers)
            throws IOException, InterruptedException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    @Test
    void eachUrlIsAnsweredAsTheTestLaidItOut() throws IOException, InterruptedException {
        SimulatedSite site = new SimulatedSite()
                .page("https://www.site.test/a", Page.status(503), Page.html("<p>a</p>"))
                .page("https://www.site.test/old", Page.redirect(301, "https://www.site.test/a"))
                .page("https://files.site.test:8443/map.xml.gz", Page.gzip("<urlset/>"));
        List<String> told = new ArrayList<>();
        site.onRequest(request -> told.add(request.url()));
        assertEquals(List.of("https://files.site.test:8443", "https://www.site.test"), site.origins());
        try (SourceHost host = SourceHost.start().serve("site", site);
             HttpClient client = HttpClient.newHttpClient()) {
            String base = host.url("site");
            assertEquals(503, get(client, base + "/www.site.test/a").statusCode());
            HttpResponse<byte[]> page = get(client, base + "/www.site.test/a");
            assertEquals(200, page.statusCode());
            assertEquals("<p>a</p>", new String(page.body(), StandardCharsets.UTF_8));
            assertEquals("text/html; charset=utf-8", page.headers().firstValue("Content-Type").orElseThrow());
            assertEquals(200, get(client, base + "/www.site.test/a").statusCode(), "the last answer again");
            HttpResponse<byte[]> moved = get(client, base + "/www.site.test/old");
            assertEquals(301, moved.statusCode());
            assertEquals("https://www.site.test/a", moved.headers().firstValue("Location").orElseThrow());
            try (GZIPInputStream gzip = new GZIPInputStream(new ByteArrayInputStream(
                    get(client, base + "/files.site.test:8443/map.xml.gz").body()))) {
                assertArrayEquals("<urlset/>".getBytes(StandardCharsets.UTF_8), gzip.readAllBytes());
            }
            assertEquals(404, get(client, base + "/www.site.test/none?x=1").statusCode());

            assertEquals(List.of("GET https://www.site.test/a", "GET https://www.site.test/a",
                    "GET https://www.site.test/a", "GET https://www.site.test/old",
                    "GET https://files.site.test:8443/map.xml.gz", "GET https://www.site.test/none?x=1"),
                    site.requests());
            assertEquals(site.requests().stream().map(line -> line.substring(4)).toList(), told);
        }
    }

    @Test
    void aPageWithAValidatorIsAnswered304ToARequestThatHasIt() throws IOException, InterruptedException {
        SimulatedSite site = new SimulatedSite().page("https://www.site.test/a",
                Page.html("<p>a</p>").with("ETag", "\"1\"").with("Last-Modified", "Mon, 01 Jun 2026 10:00:00 GMT"));
        try (SourceHost host = SourceHost.start().serve("site", site);
             HttpClient client = HttpClient.newHttpClient()) {
            String url = host.url("site") + "/www.site.test/a";
            HttpResponse<byte[]> unchanged = get(client, url, "If-None-Match", "\"1\"");
            assertEquals(304, unchanged.statusCode());
            assertEquals(0, unchanged.body().length);
            assertEquals("\"1\"", unchanged.headers().firstValue("ETag").orElseThrow());
            assertEquals(304, get(client, url, "If-Modified-Since", "Mon, 01 Jun 2026 10:00:00 GMT").statusCode());
            assertEquals(200, get(client, url, "If-None-Match", "\"2\"", "If-Modified-Since",
                    "Mon, 01 Jun 2026 10:00:00 GMT").statusCode(), "If-None-Match comes first");
            assertEquals("\"2\"", site.received().get(2).header("if-none-match"));
        }
    }

    // a case of the kit tells the site the origin a request was sent to, and the path is the URL's own
    @Test
    void theOriginOfARequestIsTheOneItsHostTells() throws IOException {
        SimulatedSite site = new SimulatedSite().page("https://www.site.test/a?b=1", Page.text("a"));
        List<Integer> statuses = new ArrayList<>();
        site.serve(new Told("https://www.site.test", "/a?b=1", statuses));
        site.serve(new Told("https://other.site.test", "/a?b=1", statuses));
        assertEquals(List.of(200, 404), statuses);
        assertEquals(List.of("GET https://www.site.test/a?b=1", "GET https://other.site.test/a?b=1"), site.requests());
        Page page = Page.text("a");
        assertThrows(IllegalArgumentException.class, () -> site.page("/relative", page));
        site.reset();
        assertEquals(List.of(), site.origins());
    }

    // an exchange whose host tells its origin, which keeps the status it is answered with
    private record Told(String origin, String target, List<Integer> statuses) implements SourceExchange {

        @Override
        public String method() {
            return "GET";
        }

        @Override
        public Map<String, List<String>> headers() {
            return Map.of();
        }

        @Override
        public byte[] body() {
            return new byte[0];
        }

        @Override
        public boolean closedByTheClient() {
            return false;
        }

        @Override
        public void answer(int status, Map<String, List<String>> headers, byte[] body) {
            statuses.add(status);
        }

        @Override
        public OutputStream stream(int status, Map<String, List<String>> headers) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void abort() {
            throw new UnsupportedOperationException();
        }
    }
}
