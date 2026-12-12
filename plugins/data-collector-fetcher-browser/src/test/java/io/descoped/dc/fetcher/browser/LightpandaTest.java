package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.AdmittedRequest;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.RequestAdmission;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The browser fetcher against a real Lightpanda, the pinned image CI starts: pages whose links a script makes, the
 * document's redirect, a navigation by a script and by a {@code meta refresh}, a window, a request to a metadata
 * address, an answer that is not HTML, and a selector. It runs only when {@code DC_BROWSER_ENDPOINT} names the
 * browser's endpoint ({@code ws://127.0.0.1:9222/}); {@code DC_BROWSER_SITE_HOST} is the host the browser reaches this
 * machine by ({@code host.docker.internal}), and {@code DC_BROWSER_SITE_BIND} the address the test's site listens on
 * ({@code 127.0.0.1} by default). The browser runs with {@code --block-private-networks}, with the one address of the
 * site exempted ({@code --block-cidrs -<address>/32}).
 */
@Timeout(120)
class LightpandaTest {

    private static final String ENDPOINT = System.getenv("DC_BROWSER_ENDPOINT");
    private static final String SITE_HOST = System.getenv().getOrDefault("DC_BROWSER_SITE_HOST",
            "host.docker.internal");
    private static final String SITE_BIND = System.getenv().getOrDefault("DC_BROWSER_SITE_BIND", "127.0.0.1");
    private static final String USER_AGENT = "data-collector/lightpanda-test";
    // what dc's host limiter was told of the page's requests, each its path and its status
    private static final List<String> TOLD = new CopyOnWriteArrayList<>();
    private static final RequestAdmission TELLS = (page, url, method, within) -> new AdmittedRequest() {
        @Override
        public boolean readsBody() {
            return false;
        }

        @Override
        public boolean answered(int status, Map<String, List<String>> headers, byte[] body) {
            TOLD.add(url.getPath() + " " + status);
            return true;
        }

        @Override
        public void failed() {
            TOLD.add(url.getPath() + " failed");
        }

        @Override
        public void close() {
            // given back
        }
    };

    private static Site site;

    @BeforeAll
    static void startSite() {
        assumeTrue(ENDPOINT != null && !ENDPOINT.isBlank(), "DC_BROWSER_ENDPOINT names no browser to test against");
        site = Site.start(SITE_BIND, SITE_HOST)
                .answer("/", Site.Answer.html("""
                        <html><head><title>list</title></head><body><main id="list"></main>
                        <script>
                          const list = document.getElementById('list');
                          for (const name of ['one', 'two']) {
                            const a = document.createElement('a');
                            a.href = '/' + name;
                            a.textContent = name;
                            list.appendChild(a);
                          }
                          fetch('/data.json').then(r => r.json()).then(data => {
                            const a = document.createElement('a');
                            a.href = data.next;
                            a.id = 'from-data';
                            a.textContent = 'next';
                            list.appendChild(a);
                          });
                          fetch('http://169.254.169.254/latest/meta-data').catch(() => {});
                        </script></body></html>
                        """))
                .answer("/data.json", Site.Answer.of("application/json",
                        "{\"next\": \"/three\"}".getBytes(StandardCharsets.UTF_8)))
                .answer("/moved", Site.Answer.redirect(302, "/landing"))
                .answer("/navigates", Site.Answer.html("""
                        <html><body><p id="first">first</p>
                        <script>setTimeout(() => { location.href = '/elsewhere'; }, 50);</script>
                        </body></html>
                        """))
                .answer("/refreshes", Site.Answer.html("""
                        <html><head><meta http-equiv="refresh" content="0;url=/elsewhere"></head>
                        <body><p>refreshing</p></body></html>
                        """))
                .answer("/opens", Site.Answer.html("""
                        <html><body><p>opener</p><script>window.open('/popup');</script></body></html>
                        """))
                .answer("/late", Site.Answer.html("""
                        <html><body><script>
                          setTimeout(() => {
                            const div = document.createElement('div');
                            div.id = 'late';
                            div.textContent = 'late';
                            document.body.appendChild(div);
                          }, 300);
                        </script></body></html>
                        """))
                .answer("/report.pdf", Site.Answer.of("application/pdf",
                        "%PDF-1.7 a report".getBytes(StandardCharsets.UTF_8)))
                .answer("/elsewhere", Site.Answer.html("<html><body>elsewhere</body></html>"))
                .answer("/popup", Site.Answer.html("<html><body>popup</body></html>"))
                .answer("/landing", Site.Answer.html("<html><body>landing</body></html>"));
    }

    @AfterAll
    static void stopSite() {
        if (site != null) {
            site.close();
        }
    }

    private static Fetcher fetcher() {
        return new BrowserFetcherProvider().open(new FetcherContext(Duration.ofSeconds(30), USER_AGENT, 1L << 20,
                url -> SITE_HOST.equals(url.getHost()), TELLS, Map.of(BrowserSettings.ENDPOINTS, ENDPOINT)));
    }

    private static Fetched fetch(String path, Map<String, Object> options) throws Exception {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put("X-Secret", List.of("s3cr3t"));
        headers.put("User-Agent", List.of(USER_AGENT));
        try (Fetcher fetcher = fetcher()) {
            return fetcher.fetch(new FetchRequest("GET", site.url(path), headers, new byte[0], options, 1));
        }
    }

    private static String text(Fetched fetched) {
        return new String(fetched.bytes().orElseThrow(), StandardCharsets.UTF_8);
    }

    private static List<Site.Received> received(String path) {
        return site.received().stream().filter(request -> request.path().equals(path)).toList();
    }

    @Test
    void thatThePageIsTheOneItsScriptsMade() throws Exception {
        Fetched fetched = fetch("/", Map.of());

        String html = text(fetched);
        assertEquals(OptionalInt.of(200), fetched.status());
        assertTrue(html.contains("href=\"/one\"") && html.contains("href=\"/two\""), html);
        assertTrue(html.contains("id=\"from-data\""), "what a request of the page gave: " + html);
        assertEquals("true", fetched.details().get("rendered"));
        assertNotEquals("0", fetched.details().get("requests-refused"), "the metadata address is refused");
        assertEquals("s3cr3t", received("/").getFirst().headers().get("x-secret"));
        Site.Received data = received("/data.json").getFirst();
        assertFalse(data.headers().containsKey("x-secret"), "a request of the page has no header of the request");
        assertEquals(USER_AGENT, data.headers().get("user-agent"));
        assertTrue(TOLD.contains("/data.json 200"), () -> "the answer of a request of the page is told to dc's host"
                + " limiter: " + TOLD);
    }

    @Test
    void thatARedirectIsGivenBackUnfollowed() throws Exception {
        Fetched fetched = fetch("/moved", Map.of());

        assertEquals(OptionalInt.of(302), fetched.status());
        assertEquals(List.of("/landing"), fetched.headers().get("location"));
        assertEquals(List.of(), received("/landing"));
    }

    @Test
    void thatANavigationByAScriptOrARefreshIsStopped() throws Exception {
        for (String path : List.of("/navigates", "/refreshes")) {
            Fetched fetched = fetch(path, Map.of());
            assertEquals(site.url(path), fetched.finalUrl());
            assertEquals("blocked", fetched.details().get("navigation"), path);
            assertFalse(text(fetched).contains("elsewhere</body>"), path);
        }
        assertEquals(List.of(), received("/elsewhere"));
    }

    @Test
    void thatAWindowIsNeverOpened() throws Exception {
        Fetched fetched = fetch("/opens", Map.of());

        assertTrue(text(fetched).contains("opener"));
        assertEquals(List.of(), received("/popup"));
    }

    @Test
    void thatASelectorIsWaitedFor() throws Exception {
        Fetched fetched = fetch("/late", Map.of("wait", "load", "selector", "#late"));

        assertTrue(text(fetched).contains("id=\"late\""), text(fetched));
    }

    @Test
    void thatADocumentThatIsNotHtmlIsGivenAsItCame() throws Exception {
        Fetched fetched = fetch("/report.pdf", Map.of());

        assertArrayEquals("%PDF-1.7 a report".getBytes(StandardCharsets.UTF_8), fetched.bytes().orElseThrow());
        assertEquals("false", fetched.details().get("rendered"));
    }
}
