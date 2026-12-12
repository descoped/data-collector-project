package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchFailedException;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.SessionRequest;
import io.descoped.dc.fetcher.browser.simulator.ScriptedBrowser;
import io.descoped.dc.fetcher.browser.simulator.ScriptedBrowser.Decision;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Predicate;

import static io.descoped.dc.api.fetch.RequestAdmission.UNLIMITED;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What the browser fetcher holds, against the scripted browser of the tests and a site on this machine: the
 * document's redirect given back to dc, a navigation of the page stopped, the page's requests held to dc's guard and
 * counted, no header of the request but on the document's, the most of a body, and a deadline that frees the slot.
 */
@Timeout(60)
class BrowserFetcherTest {

    private static final String SECRET = "X-Secret";
    private static final String USER_AGENT = "data-collector/test";

    private ScriptedBrowser browser;
    private Site site;
    private final List<Fetcher> opened = new ArrayList<>();

    @BeforeEach
    void start() {
        browser = ScriptedBrowser.start();
        site = Site.start();
    }

    @AfterEach
    void stop() {
        opened.forEach(Fetcher::close);
        site.close();
        browser.close();
    }

    // a fetcher of a run whose guard lets requests go to the site alone, unless the test lets more
    private Fetcher fetcher(Duration timeout, long most, Predicate<URI> reachable, Map<String, String> more) {
        Map<String, String> configuration = new LinkedHashMap<>(more);
        configuration.putIfAbsent(BrowserSettings.ENDPOINTS, browser.endpoint().toString());
        Fetcher fetcher = new BrowserFetcherProvider().open(new FetcherContext(timeout, USER_AGENT, most, reachable,
                UNLIMITED, configuration));
        opened.add(fetcher);
        return fetcher;
    }

    private Fetcher fetcher() {
        return fetcher(Duration.ofSeconds(10), 1L << 20, url -> false, Map.of());
    }

    private FetchRequest request(String path, Map<String, Object> options) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put(SECRET, List.of("s3cr3t"));
        headers.put("User-Agent", List.of(USER_AGENT));
        return new FetchRequest("GET", site.url(path), headers, new byte[0], options, 1);
    }

    private static String text(Fetched fetched) {
        return new String(fetched.bytes().orElseThrow(), StandardCharsets.UTF_8);
    }

    private List<Decision> decisions(String kind) {
        return browser.decisions().stream().filter(decision -> decision.kind().equals(kind)).toList();
    }

    @Test
    void thatAPageIsRenderedAndItsDocumentAloneGetsTheRequestsHeaders() throws Exception {
        site.answer("/", new Site.Answer(200, Map.of("Content-Type", "text/html; charset=iso-8859-1",
                        "ETag", "\"v1\"", "Last-Modified", "Mon, 07 Dec 2026 10:00:00 GMT"), ("<html><body><main>"
                        + "<link rel=\"scripted-request\" href=\"/app.js\">"
                        + "<template data-scripted-render><a href=\"/rendered\">rendered</a></template>"
                        + "</main></body></html>").getBytes(StandardCharsets.ISO_8859_1)))
                .answer("/app.js", Site.Answer.of("text/javascript", "1".getBytes(StandardCharsets.UTF_8)));
        Fetched fetched = fetcher().fetch(request("/", Map.of()));

        assertEquals(OptionalInt.of(200), fetched.status());
        assertEquals(site.url("/"), fetched.finalUrl());
        assertEquals("text/html; charset=utf-8", fetched.contentType().orElseThrow());
        assertEquals(List.of("text/html; charset=utf-8"), fetched.headers().get("content-type"),
                "the headers describe the rendered body, not the source's");
        assertEquals(List.of("\"v1\""), fetched.headers().get("etag"), "the validators of the source's document");
        assertEquals(List.of("Mon, 07 Dec 2026 10:00:00 GMT"), fetched.headers().get("last-modified"));
        assertTrue(text(fetched).contains("<a href=\"/rendered\">rendered</a>"), "the page as its script made it");
        assertEquals("true", fetched.details().get("rendered"));
        assertEquals("networkidle", fetched.details().get("wait"));
        assertEquals("1", fetched.details().get("requests"));
        assertEquals("0", fetched.details().get("requests-refused"));
        assertEquals(ScriptedBrowser.PRODUCT, fetched.details().get("browser"));

        Decision document = decisions("document").getFirst();
        assertEquals("s3cr3t", document.headers().get("x-secret"), "the document gets the request's headers");
        assertEquals(USER_AGENT, document.headers().get("user-agent"));
        Decision script = decisions("request").getFirst();
        assertTrue(script.continued(), "a request to the page's own origin is let through");
        assertFalse(script.headers().containsKey("x-secret"), "no other request gets the request's headers");
        assertEquals(USER_AGENT, script.headers().get("user-agent"), "every request has dc's User-Agent");
        assertEquals(List.of("/", "/app.js"), site.paths());
    }

    @Test
    void thatARedirectOfTheDocumentIsGivenBackUnfollowed() throws Exception {
        site.answer("/moved", Site.Answer.redirect(301, "http://elsewhere.example/landing"));
        Fetched fetched = fetcher().fetch(request("/moved", Map.of()));

        assertEquals(OptionalInt.of(301), fetched.status());
        assertEquals(List.of("http://elsewhere.example/landing"), fetched.headers().get("location"));
        assertArrayEquals(new byte[0], fetched.bytes().orElseThrow());
        assertEquals("false", fetched.details().get("rendered"));
        assertEquals(List.of("/moved"), site.paths(), "the browser follows nothing of the document");
        assertEquals(1, browser.decisions().size(), "nothing but the document was let through");
    }

    @Test
    void thatAnAnswerThatIsNotHtmlIsGivenAsTheSourceGaveIt() throws Exception {
        byte[] pdf = "%PDF-1.7 a document".getBytes(StandardCharsets.UTF_8);
        site.answer("/report.pdf", Site.Answer.of("application/pdf", pdf))
                .answer("/gone", new Site.Answer(410, Map.of("Content-Type", "text/html"),
                        "<html>gone</html>".getBytes(StandardCharsets.UTF_8)));
        Fetcher fetcher = fetcher();
        Fetched report = fetcher.fetch(request("/report.pdf", Map.of()));
        assertArrayEquals(pdf, report.bytes().orElseThrow());
        assertEquals("application/pdf", report.contentType().orElseThrow());
        assertEquals("false", report.details().get("rendered"));

        Fetched gone = fetcher.fetch(request("/gone", Map.of()));
        assertEquals(OptionalInt.of(410), gone.status());
        assertEquals("<html>gone</html>", text(gone), "an answer that is not a success is not rendered");
    }

    @Test
    void thatANavigationOfThePageIsStoppedAndThePageTakenAsItStands() throws Exception {
        site.answer("/", Site.Answer.html("<html><body><p id=\"first\">first</p>"
                        + "<link rel=\"scripted-navigate\" href=\"/second\"></body></html>"))
                .answer("/second", Site.Answer.html("<html><body>second</body></html>"));
        Fetched fetched = fetcher().fetch(request("/", Map.of()));

        assertEquals(site.url("/"), fetched.finalUrl(), "the URL is the request's");
        assertTrue(text(fetched).contains("first"), "the page as it stood before the navigation");
        assertEquals("blocked", fetched.details().get("navigation"));
        assertFalse(decisions("navigation").getFirst().continued());
        assertEquals(List.of("/"), site.paths(), "the navigation was never made");
    }

    @Test
    void thatAWindowOrAFrameIsNeverLoaded() throws Exception {
        site.answer("/", Site.Answer.html("<html><body>page<link rel=\"scripted-window\" href=\"/popup\">"
                        + "</body></html>"))
                .answer("/popup", Site.Answer.html("<html>popup</html>"));
        Fetched fetched = fetcher().fetch(request("/", Map.of()));

        assertEquals("1", fetched.details().get("requests-refused"));
        assertFalse(decisions("window").getFirst().continued());
        assertEquals(List.of("/"), site.paths());
    }

    @Test
    void thatARequestOfThePageGoesOnlyWhereTheGuardLetsIt() throws Exception {
        site.answer("/", Site.Answer.html("<html><body>"
                        + "<link rel=\"scripted-request\" href=\"http://169.254.169.254/latest/meta-data\">"
                        + "<link rel=\"scripted-request\" href=\"http://10.1.2.3/inside\">"
                        + "<link rel=\"scripted-request\" href=\"/hop\">"
                        + "<link rel=\"scripted-request\" href=\"http://cdn.example/lib.js\">"
                        + "</body></html>"))
                .answer("/hop", Site.Answer.redirect(302, "http://192.168.1.1/router"));
        Predicate<URI> guard = url -> "cdn.example".equals(url.getHost());
        Fetched fetched = fetcher(Duration.ofSeconds(10), 1L << 20, guard, Map.of()).fetch(request("/", Map.of()));

        List<Decision> requests = decisions("request");
        assertEquals(List.of(site.url("/hop").toString(), "http://cdn.example/lib.js"), requests.stream()
                .filter(Decision::continued).map(Decision::url).sorted().toList(), "the guard's and the origin's");
        assertEquals(List.of("http://10.1.2.3/inside", "http://169.254.169.254/latest/meta-data",
                        "http://192.168.1.1/router"),
                requests.stream().filter(decision -> !decision.continued()).map(Decision::url).sorted().toList(),
                "a private, a metadata address and a redirect's hop to one are refused");
        assertEquals("2", fetched.details().get("requests"));
        assertEquals("3", fetched.details().get("requests-refused"));
    }

    @Test
    void thatAPageMakesAtMostTheRequestsTheOperatorLets() throws Exception {
        site.answer("/", Site.Answer.html("<html><body><link rel=\"scripted-request\" href=\"/a.js\">"
                + "<link rel=\"scripted-request\" href=\"/b.js\"><link rel=\"scripted-request\" href=\"/c.js\">"
                + "</body></html>"));
        Fetched fetched = fetcher(Duration.ofSeconds(10), 1L << 20, url -> false,
                Map.of(BrowserSettings.PAGE_REQUESTS, "1")).fetch(request("/", Map.of()));

        assertEquals("1", fetched.details().get("requests"));
        assertEquals("2", fetched.details().get("requests-refused"));
    }

    @Test
    void thatTheMostOfABodyHolds() {
        site.answer("/", Site.Answer.html("<html><body>" + "x".repeat(4096) + "</body></html>"))
                .answer("/data.bin", Site.Answer.of("application/octet-stream", new byte[4096]));
        Fetcher fetcher = fetcher(Duration.ofSeconds(10), 1024, url -> false, Map.of());

        assertThrows(BodyTooLargeException.class, () -> fetcher.fetch(request("/", Map.of())));
        assertThrows(BodyTooLargeException.class, () -> fetcher.fetch(request("/data.bin", Map.of())));
    }

    @Test
    void thatASelectorIsWaitedFor() throws Exception {
        site.answer("/", Site.Answer.html("<html><head><meta name=\"scripted-render-after\" content=\"300\">"
                + "</head><body><template data-scripted-render><div id=\"late\">late</div></template></body>"
                + "</html>"));
        Fetched fetched = fetcher().fetch(request("/", Map.of("wait", "load", "selector", "#late")));

        assertTrue(text(fetched).contains("<div id=\"late\">late</div>"));
        assertEquals("load", fetched.details().get("wait"));
    }

    @Test
    void thatAPageThatIsNeverReadyFailsAtTheDeadlineAndFreesItsSlot() throws Exception {
        site.answer("/", Site.Answer.html("<html><head><meta name=\"scripted-idle\" content=\"never\"></head>"
                + "<body>busy</body></html>"));
        Fetcher fetcher = fetcher(Duration.ofSeconds(2), 1L << 20, url -> false,
                Map.of(BrowserSettings.SLOTS, "1"));
        long start = System.nanoTime();
        IOException failed = assertThrows(IOException.class, () -> fetcher.fetch(request("/", Map.of())));
        assertTrue(failed.getMessage().contains("networkidle"), failed::getMessage);
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(2)) < 0,
                "the attempt ends before dc's timeout");
        // the one slot is free again: the next page is fetched
        Fetched next = fetcher.fetch(request("/", Map.of("wait", "load")));
        assertEquals("true", next.details().get("rendered"));
        long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (browser.open() > 0 && System.nanoTime() < until) {
            Thread.sleep(20);
        }
        assertEquals(0, browser.open(), "every connection is closed");
    }

    @Test
    void thatAnInterruptEndsTheFetchAndFreesItsSlot() throws Exception {
        site.answer("/", Site.Answer.html("<html><head><meta name=\"scripted-idle\" content=\"never\"></head>"
                + "<body>busy</body></html>"));
        Fetcher fetcher = fetcher(Duration.ofSeconds(30), 1L << 20, url -> false, Map.of(BrowserSettings.SLOTS, "1"));
        Thread thread = Thread.ofPlatform().start(() -> assertThrows(InterruptedException.class,
                () -> fetcher.fetch(request("/", Map.of()))));
        Thread.sleep(500);
        thread.interrupt();
        thread.join(5000);
        assertFalse(thread.isAlive(), "the fetch ended at its interrupt");
        assertEquals("true", fetcher.fetch(request("/", Map.of("wait", "load"))).details().get("rendered"),
                "the slot is free again");
    }

    @Test
    void thatTheSlotsBoundThePagesRenderedAtOnce() throws Exception {
        try (ScriptedBrowser one = ScriptedBrowser.start(1)) {
            site.answer("/", Site.Answer.html("<html><body>page</body></html>"));
            Fetcher fetcher = fetcher(Duration.ofSeconds(20), 1L << 20, url -> false,
                    Map.of(BrowserSettings.ENDPOINTS, one.endpoint().toString(), BrowserSettings.SLOTS, "1"));
            try (ExecutorService pages = Executors.newFixedThreadPool(4)) {
                List<Future<Fetched>> fetched = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    Callable<Fetched> page = () -> fetcher.fetch(request("/", Map.of("wait", "load")));
                    fetched.add(pages.submit(page));
                }
                for (Future<Fetched> page : fetched) {
                    assertEquals("true", page.get().details().get("rendered"));
                }
            }
            assertEquals(4, one.connections(), "one connection a page, one at a time: none was turned away");
        }
    }

    @Test
    void thatAFetcherIsNotOpenedWithoutAnEndpointAndOptionsAreChecked() {
        BrowserFetcherProvider provider = new BrowserFetcherProvider();
        FetcherContext none = new FetcherContext(Duration.ofSeconds(1), USER_AGENT, 1024, url -> false, UNLIMITED,
                Map.of());
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class, () -> provider.open(none));
        assertTrue(refused.getMessage().contains(BrowserSettings.ENDPOINTS));
        FetcherContext notWebSocket = new FetcherContext(Duration.ofSeconds(1), USER_AGENT, 1024, url -> false,
                UNLIMITED, Map.of(BrowserSettings.ENDPOINTS, "http://browser:9222"));
        assertThrows(IllegalArgumentException.class, () -> provider.open(notWebSocket));
        assertEquals(1, provider.check(Map.of("wait", "never")).size());
        assertEquals(1, provider.check(Map.of("selector", " ")).size());
        assertEquals(List.of(), provider.check(Map.of("wait", "load", "selector", "main a")));
    }

    @Test
    void thatABrowserThatCannotBeReachedFailsTheAttempt() {
        site.answer("/", Site.Answer.html("<html>page</html>"));
        int closedPort;
        try (ScriptedBrowser gone = ScriptedBrowser.start()) {
            closedPort = gone.endpoint().getPort();
        }
        Fetcher fetcher = fetcher(Duration.ofSeconds(5), 1024, url -> false,
                Map.of(BrowserSettings.ENDPOINTS, "ws://127.0.0.1:" + closedPort + "/"));
        IOException failed = assertThrows(IOException.class, () -> fetcher.fetch(request("/", Map.of())));
        assertFalse(failed.getMessage().contains(String.valueOf(closedPort)), "the endpoint is not shown");
        assertEquals(List.of(), site.paths());
    }

    // a browser that refuses the connection, as Lightpanda answers 403 to a Host other than its --advertise-host name,
    // fails the attempt with a reason dc logs: the status, and what to do
    @Test
    void thatABrowserThatRefusesTheConnectionSaysWhy() {
        site.answer("/page", Site.Answer.html("<html>page</html>"));
        try (Site refusing = Site.start()) {
            refusing.answer("/", new Site.Answer(403, Map.of(), new byte[0]));
            Fetcher fetcher = fetcher(Duration.ofSeconds(5), 1024, url -> false,
                    Map.of(BrowserSettings.ENDPOINTS, "ws://127.0.0.1:" + refusing.url("/").getPort() + "/"));
            FetchFailedException failed = assertThrows(FetchFailedException.class,
                    () -> fetcher.fetch(request("/page", Map.of())));
            assertTrue(failed.reason().contains("403") && failed.reason().contains("--advertise-host"),
                    failed::reason);
        }
        assertEquals(List.of(), site.paths());
    }

    @Test
    void thatAChromiumEndpointIsTheHttpUrlOfItsDevToolsServer() {
        BrowserFetcherProvider provider = new BrowserFetcherProvider();
        for (String wrong : List.of("ws://chromium:9222/", "http://chromium", "http://chromium:9222/json",
                "http://user@chromium:9222")) {
            FetcherContext context = new FetcherContext(Duration.ofSeconds(1), USER_AGENT, 1024, url -> false,
                    UNLIMITED, Map.of(BrowserSettings.CHROMIUM_ENDPOINTS, wrong));
            IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                    () -> provider.open(context), wrong);
            assertTrue(refused.getMessage().contains(BrowserSettings.CHROMIUM_ENDPOINTS));
            assertFalse(refused.getMessage().contains("chromium:"), "the value is not shown");
        }
        assertTrue(provider.sessions());
        assertEquals(1, provider.check(Map.of("engine", "firefox")).size());
        assertEquals(List.of(), provider.check(Map.of("engine", "chromium")));
    }

    // Chromium opens sessions, Lightpanda renders pages: each engine is asked only for its own
    @Test
    void thatEachEngineDoesItsOwnWork() {
        Fetcher chromiumOnly = new BrowserFetcherProvider().open(new FetcherContext(Duration.ofSeconds(2), USER_AGENT,
                1024, url -> false, UNLIMITED, Map.of(BrowserSettings.CHROMIUM_ENDPOINTS, "http://127.0.0.1:9")));
        opened.add(chromiumOnly);
        FetchFailedException noLightpanda = assertThrows(FetchFailedException.class,
                () -> chromiumOnly.fetch(request("/", Map.of())));
        assertTrue(noLightpanda.reason().contains(BrowserSettings.ENDPOINTS), noLightpanda::reason);
        assertThrows(FetchFailedException.class, () -> chromiumOnly.fetch(request("/", Map.of("engine", "chromium"))));
        assertThrows(FetchFailedException.class, () -> chromiumOnly.session(new SessionRequest(site.url("/"),
                Map.of())), "a session needs engine = 'chromium'");
        assertThrows(FetchFailedException.class, () -> chromiumOnly.session(new SessionRequest(site.url("/"),
                Map.of("engine", "chromium", "wait", "load"))), "wait is a page's");

        FetchFailedException noChromium = assertThrows(FetchFailedException.class, () -> fetcher().session(
                new SessionRequest(site.url("/"), Map.of("engine", "chromium"))));
        assertTrue(noChromium.reason().contains(BrowserSettings.CHROMIUM_ENDPOINTS), noChromium::reason);
        assertEquals(0, browser.connections());
        assertEquals(List.of(), site.paths());
    }

    // no session opens without the operator's egress proxy, nor at a URL dc's guard refuses: before a browser is asked
    @Test
    void thatASessionFailsClosed() {
        Fetcher noProxy = new BrowserFetcherProvider().open(new FetcherContext(Duration.ofSeconds(2), USER_AGENT,
                1024, url -> true, UNLIMITED, Map.of(BrowserSettings.CHROMIUM_ENDPOINTS, "http://127.0.0.1:9")));
        opened.add(noProxy);
        FetchFailedException closed = assertThrows(FetchFailedException.class, () -> noProxy.session(
                new SessionRequest(site.url("/"), Map.of("engine", "chromium"))));
        assertTrue(closed.reason().contains(BrowserSettings.CHROMIUM_EGRESS), closed::reason);

        Fetcher guarded = new BrowserFetcherProvider().open(new FetcherContext(Duration.ofSeconds(2), USER_AGENT,
                1024, url -> false, UNLIMITED, Map.of(BrowserSettings.CHROMIUM_ENDPOINTS, "http://127.0.0.1:9",
                BrowserSettings.CHROMIUM_EGRESS, "http://egress:3128")));
        opened.add(guarded);
        FetchFailedException refused = assertThrows(FetchFailedException.class, () -> guarded.session(
                new SessionRequest(site.url("/"), Map.of("engine", "chromium"))));
        assertTrue(refused.reason().contains("guard"), refused::reason);
        BrowserFetcherProvider provider = new BrowserFetcherProvider();
        FetcherContext noScheme = new FetcherContext(Duration.ofSeconds(1), USER_AGENT, 1024, url -> false,
                UNLIMITED, Map.of(BrowserSettings.CHROMIUM_ENDPOINTS, "http://127.0.0.1:9",
                BrowserSettings.CHROMIUM_EGRESS, "egress:3128"));
        assertThrows(IllegalArgumentException.class, () -> provider.open(noScheme));
    }

    // a Chromium that cannot be reached fails the opening within its time, and its endpoint is free again
    @Test
    void thatAChromiumThatCannotBeReachedFailsTheOpening() {
        int closedPort;
        try (Site gone = Site.start()) {
            closedPort = gone.url("/").getPort();
        }
        SlotPool pool = new SlotPool(List.of(URI.create("http://127.0.0.1:" + closedPort)), 1);
        FetcherContext context = new FetcherContext(Duration.ofSeconds(2), USER_AGENT, 1024, url -> true, UNLIMITED,
                Map.of());
        try (java.net.http.HttpClient client = java.net.http.HttpClient.newHttpClient()) {
            FetchFailedException failed = assertThrows(FetchFailedException.class, () -> ChromiumSession.open(pool,
                    URI.create("http://egress:3128"), client, new SessionRequest(site.url("/"), Map.of()), context,
                    _ -> {
                    }));
            assertFalse(failed.reason().contains(String.valueOf(closedPort)), failed::reason);
        }
        assertEquals(0, pool.used());
    }

    // the rule of the protocol: a session enables no domain and asks the browser to report nothing a page does, but
    // Fetch for the one pattern of a login's redirect, whose paused navigation it fails; it keeps that event alone
    @Test
    void thatASessionSendsNoCommandThatMakesTheBrowserReport() {
        Set<String> redirect = Set.of("Fetch.enable", "Fetch.failRequest");
        for (String command : ChromiumSession.COMMANDS) {
            if (redirect.contains(command)) {
                continue;
            }
            assertFalse(command.endsWith(".enable"), command);
            String domain = command.substring(0, command.indexOf('.'));
            assertFalse(Set.of("Network", "Fetch", "Log", "Console", "DOM", "DOMStorage", "Audits", "Security",
                    "Performance", "Debugger", "Profiler").contains(domain), command);
        }
        for (String reporting : List.of("Target.setDiscoverTargets", "Target.setAutoAttach", "Page.enable",
                "Page.setLifecycleEventsEnabled", "Runtime.enable", "Runtime.evaluate", "Network.enable",
                "Fetch.continueRequest", "Fetch.getResponseBody", "DOM.getDocument", "Page.captureScreenshot")) {
            assertFalse(ChromiumSession.COMMANDS.contains(reporting), reporting);
        }
        assertEquals(Set.of("Fetch.requestPaused"), ChromiumSession.EVENTS);
    }

    @Test
    void thatOnlyAGetIsRendered() {
        Fetcher fetcher = fetcher();
        FetchRequest post = new FetchRequest("POST", site.url("/"), Map.of(), new byte[0], Map.of(), 1);
        assertThrows(IOException.class, () -> fetcher.fetch(post));
        assertEquals(0, browser.connections());
    }
}
