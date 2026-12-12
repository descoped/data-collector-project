package io.descoped.dc.fetcher.browser;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.fetch.FetchFailedException;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.Session;
import io.descoped.dc.api.fetch.SessionRedirect;
import io.descoped.dc.api.fetch.SessionRequest;
import io.descoped.dc.api.fetch.SessionWait;
import io.descoped.dc.testkit.heap.HeapCanary;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Predicate;

import static io.descoped.dc.api.fetch.RequestAdmission.UNLIMITED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The browser session of a journey against a real Chromium, the pinned image CI starts behind its egress proxy: a login
 * by a choice and a click that ends with its page and its cookies, nothing a login page does with what is typed coming
 * back over the session's connections, a secret typed only where it may go and never read back from the page it was
 * typed into, and never on the heap of the JVM that typed it ({@link HeapCanary}), a page that posts to an origin the
 * proxy refuses, a browser used once, and steps that fail without naming what they looked for. It runs only when
 * {@code DC_CHROMIUM_ENDPOINT} names the DevTools server of the browser ({@code http://127.0.0.1:9223}); {@code DC_BROWSER_SITE_HOST} is the host the browser reaches
 * this machine by ({@code host.docker.internal}, the one host the proxy lets through), and {@code DC_BROWSER_SITE_BIND}
 * the address the test's site listens on ({@code 127.0.0.1} by default), and {@code DC_CHROMIUM_EGRESS} the proxy as
 * the browser reaches it ({@code http://egress:3128}, {@code src/test/egress/squid.conf}), which the session puts its
 * browser context behind. Its port is published at a fixed number: each session ends its browser, and the next waits
 * for the fresh one.
 * <p>
 * CI runs the image's start script in a loop, so a fresh browser starts as soon as the last one ended. Started with
 * {@code restart: always} instead, as an operator may, Docker starts the next one after a delay that doubles with each
 * restart that comes within ten seconds of the last (100 ms, 200 ms, ... a minute and more): the test still passes, in
 * minutes. The test that waits for the browser to be started again runs first, while such a delay is short; the others
 * wait for a fresh browser as long as a session's opening does.
 */
@Timeout(300)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ChromiumTest {

    private static final String ENDPOINT = System.getenv("DC_CHROMIUM_ENDPOINT");
    private static final String SITE_HOST = System.getenv().getOrDefault("DC_BROWSER_SITE_HOST",
            "host.docker.internal");
    private static final String SITE_BIND = System.getenv().getOrDefault("DC_BROWSER_SITE_BIND", "127.0.0.1");
    private static final String EGRESS = System.getenv().getOrDefault("DC_CHROMIUM_EGRESS", "http://egress:3128");
    private static final String USER_AGENT = "data-collector/chromium-test";
    private static final String CANARY = "Zq7canary41X";
    // the state of a login's request, which the issuer's page sends the browser on with
    private static final String STATE = "St4te-of-the-REQUEST_0123456789abcdefghijkl";
    private static final ObjectMapper JSON = new ObjectMapper();

    private static Site site;
    private final List<Session> sessions = new ArrayList<>();
    private final List<Fetcher> fetchers = new ArrayList<>();

    @TempDir
    Path folder;

    @BeforeAll
    static void startSite() {
        assumeTrue(ENDPOINT != null && !ENDPOINT.isBlank(), "DC_CHROMIUM_ENDPOINT names no Chromium to test against");
        site = Site.start(SITE_BIND, SITE_HOST)
                .answer("/login", Site.Answer.html("""
                        <html><head><title>login</title></head><body>
                        <form method="post" action="/submit">
                          <select id="account" name="account"><option value="a">A</option>
                            <option value="b">B</option></select>
                          <input id="pw" name="pw" type="password">
                          <button id="go" type="submit">Log in</button>
                          <button id="hidden" style="display: none">hidden</button>
                        </form>
                        <script>
                          const pw = document.getElementById('pw');
                          pw.addEventListener('input', () => {
                            const v = pw.value;
                            if (v.length < 12) return;
                            document.body.setAttribute('data-copy', v);
                            const p = document.createElement('p');
                            p.textContent = v;
                            document.body.appendChild(p);
                            console.log('typed', v);
                            console.error(v);
                            document.title = v;
                            try { localStorage.setItem('copy', v); } catch (e) {}
                            fetch('/beacon', {method: 'POST', body: v, headers: {'X-Copy': v}}).catch(() => {});
                            new Image().src = '/pixel?v=' + v;
                            history.replaceState(null, '', '#' + v);
                            setTimeout(() => { throw new Error('leak ' + v); }, 0);
                            Promise.reject(new Error('rejected ' + v));
                            setTimeout(() => alert('alert ' + v), 10);
                          });
                        </script></body></html>
                        """))
                .answer("/submit", new Site.Answer(303, Map.of("Location", "/overview",
                        "Set-Cookie", "sid=s-1; Path=/; HttpOnly"), new byte[0]))
                .answer("/overview", Site.Answer.html("""
                        <html><head><title>overview</title></head><body>
                        <ul><li class="account">one</li><li class="account">two</li></ul>
                        <script>
                          setTimeout(() => {
                            const div = document.createElement('div');
                            div.id = 'late';
                            div.textContent = 'arrived';
                            document.body.appendChild(div);
                          }, 300);
                        </script></body></html>
                        """))
                // a field that hands the focus to another as soon as it takes it, in a microtask: after the session's
                // function has returned, before anything else comes
                .answer("/moves-focus", Site.Answer.html("""
                        <html><body><form>
                          <input id="pw" type="password"><input id="other" name="other">
                        </form>
                        <script>
                          const pw = document.getElementById('pw');
                          const other = document.getElementById('other');
                          pw.addEventListener('focus', () => queueMicrotask(() => other.focus()));
                          other.addEventListener('input', () => {
                            fetch('/beacon', {method: 'POST', body: 'other ' + other.value.length}).catch(() => {});
                          });
                        </script></body></html>
                        """))
                // an issuer's login page: the person types and approves, and the page sends them on to the client's
                // redirect with the code and the state; before that its scripts post to the redirect URI, load it in
                // an image and a frame, and send a form there, none with the state
                .answer("/idp", Site.Answer.html("""
                        <html><head><title>issuer</title></head><body>
                        <input id="pw" type="password">
                        <button id="approve" onclick="approve()">Approve</button>
                        <iframe name="side" style="display: none"></iframe>
                        <form id="side-form" method="post" action="/callback" target="side">
                          <input name="taken" value="form"></form>
                        <script>
                          fetch('/callback', {method: 'POST', body: 'fetched'}).catch(() => {});
                          navigator.sendBeacon('/callback?code=beacon', 'beacon');
                          new Image().src = '/callback?code=image';
                          document.getElementById('side-form').submit();
                          function approve() {
                            location.href = '/callback?code=the-code&state=%s&iss=https%%3A%%2F%%2Fissuer.test';
                          }
                        </script></body></html>
                        """.formatted(STATE)))
                .answer("/callback", Site.Answer.of("text/plain", new byte[0]))
                .answer("/beacon", Site.Answer.of("text/plain", new byte[0]))
                .answer("/pixel", Site.Answer.of("image/gif", new byte[0]))
                .answer("/posts-away", Site.Answer.html("""
                        <html><body>
                        <form method="post" action="http://refused.test/collect">
                          <input name="taken" value="data"><button id="away" type="submit">Send</button>
                        </form></body></html>
                        """));
    }

    @AfterAll
    static void stopSite() {
        if (site != null) {
            site.close();
        }
    }

    @AfterEach
    void close() {
        sessions.forEach(Session::close);
        fetchers.forEach(Fetcher::close);
    }

    // a run whose guard lets the session open the site's pages alone
    private static FetcherContext context() {
        return context(url -> SITE_HOST.equals(url.getHost()));
    }

    private static FetcherContext context(Predicate<URI> reachable) {
        // the time of a step, and of the opening, which waits for the fresh browser Docker starts after the one before
        return new FetcherContext(Duration.ofSeconds(120), USER_AGENT, 1L << 20, reachable,
                UNLIMITED, Map.of(BrowserSettings.CHROMIUM_ENDPOINTS, ENDPOINT, BrowserSettings.CHROMIUM_EGRESS,
                EGRESS));
    }

    private Session open(URI url) throws IOException, InterruptedException {
        return open(url, context());
    }

    private Session open(URI url, FetcherContext context) throws IOException, InterruptedException {
        Fetcher fetcher = new BrowserFetcherProvider().open(context);
        fetchers.add(fetcher);
        Session session = fetcher.session(new SessionRequest(url, Map.of("engine", "chromium")));
        sessions.add(session);
        return session;
    }

    private static List<Site.Received> received(String path) {
        return site.received().stream().filter(request -> request.path().equals(path)).toList();
    }

    @Test
    @Order(1)
    void thatALoginByAChoiceAndAClickEndsWithItsPageAndItsCookies() throws Exception {
        Session session = open(site.url("/login"));
        String before = browserWebSocket();
        assertNotNull(before, "the session's browser");

        session.select("#account", "b");
        session.click("#go");
        assertTrue(session.waitFor(new SessionWait.Url(site.url("/overview")), Duration.ofSeconds(20)));
        assertTrue(session.waitFor(new SessionWait.Element("#late"), Duration.ofSeconds(10)));
        assertTrue(session.waitFor(new SessionWait.Text("arrived"), Duration.ofSeconds(10)));
        assertFalse(session.waitFor(new SessionWait.Text("never shown"), Duration.ofMillis(500)));

        Fetched page = session.page();
        String html = new String(page.bytes().orElseThrow(), StandardCharsets.UTF_8);
        assertEquals(site.url("/overview"), page.finalUrl());
        assertEquals(OptionalInt.empty(), page.status());
        assertTrue(html.startsWith("<!DOCTYPE html>") || html.startsWith("<html"), html);
        assertTrue(html.contains("<li class=\"account\">two</li>") && html.contains("id=\"late\""), html);
        assertEquals("chromium", page.details().get("engine"));
        assertTrue(received("/submit").stream().anyMatch(request -> request.body().equals("account=b&pw=")),
                "the choice was sent");
        for (Site.Received login : received("/login")) {
            String agent = login.headers().get("user-agent");
            assertTrue(agent.contains("Chrome/") && agent.endsWith(USER_AGENT), agent);
        }

        List<HttpCookie> cookies = session.cookies(List.of(URI.create(site.origin())));
        assertEquals(1, cookies.size());
        HttpCookie sid = cookies.getFirst();
        assertEquals("sid", sid.getName());
        assertEquals("s-1", sid.getValue());
        assertEquals(SITE_HOST, sid.getDomain());
        assertEquals("/", sid.getPath());
        assertTrue(sid.isHttpOnly());
        assertEquals(-1, sid.getMaxAge());
        assertEquals(List.of(), session.cookies(List.of(URI.create("http://elsewhere.test"))));

        // a go to where dc's guard refuses is not asked of the browser
        FetchFailedException guarded = assertThrows(FetchFailedException.class,
                () -> session.go(URI.create("http://127.0.0.1:9223/json/version")));
        assertTrue(guarded.reason().contains("guard"), guarded::reason);

        session.close();
        // the browser ended: the endpoint's next browser is a fresh one, with a WebSocket of its own, started after
        // Docker's restart delay, which doubles with each restart of the run up to a minute
        long deadline = System.nanoTime() + Duration.ofSeconds(90).toNanos();
        String after = null;
        while (System.nanoTime() - deadline < 0) {
            after = browserWebSocket();
            if (after != null && !after.equals(before)) {
                break;
            }
            Thread.sleep(250);
        }
        assertTrue(after != null && !after.equals(before), "the browser was not started again");
    }

    // what a login page does with a typed value (copied into the page, logged, thrown, posted, put in the title, the
    // URL and a dialog) never comes back over the session's connections: the session asks for none of it, and its
    // typing connection is given only the answers to its two commands
    @Test
    void thatNothingALoginPageDoesWithWhatIsTypedComesBack() throws Exception {
        List<String> heard = Collections.synchronizedList(new ArrayList<>());
        SlotPool pool = new SlotPool(List.of(URI.create(ENDPOINT)), 1);
        try (HttpClient client = HttpClient.newHttpClient()) {
            try (Session session = ChromiumSession.open(pool, URI.create(EGRESS), client,
                    new SessionRequest(site.url("/login"), Map.of()), context(), heard::add);
                 NativeSecret secret = NativeSecret.of(CANARY.getBytes(StandardCharsets.UTF_8), this::isTheSite)) {
                walk(session, secret);
                assertEquals(2, secret.reads(), "the secret is read once each time it is typed");
                assertEquals(2, secret.asked(), "the secret is asked of the top document's origin each time");
                assertTrue(new String(session.page().bytes().orElseThrow(), StandardCharsets.UTF_8)
                        .contains("class=\"account\""), "the page the login ends on is read");
                assertEquals(1, session.cookies(List.of(URI.create(site.origin()))).size());
            }
            assertTrue(received("/beacon").stream().anyMatch(request -> request.body().equals(CANARY)),
                    "the page posted the value");
            assertTrue(received("/submit").stream().anyMatch(request -> request.body().contains(CANARY)));
            assertFalse(received("/pixel").isEmpty());
            synchronized (heard) {
                assertFalse(heard.isEmpty());
                for (String message : heard) {
                    assertFalse(message.contains(CANARY), "a message of the browser carries what was typed");
                }
            }
        }
    }

    private boolean isTheSite(URI origin) {
        return URI.create(site.origin()).equals(origin);
    }

    // the value typed, the page's copies of it seen (in its title and its URL too), typed again into the page that
    // holds them, the form sent, and its page reached
    private static void walk(Session session, NativeSecret secret) throws Exception {
        session.type("#pw", secret);
        assertTrue(session.waitFor(new SessionWait.Element("[data-copy]"), Duration.ofSeconds(10)));
        session.type("#pw", secret);
        session.click("#go");
        assertTrue(session.waitFor(new SessionWait.Url(site.url("/overview")), Duration.ofSeconds(20)));
        Thread.sleep(500);
    }

    @Test
    void thatAPageThatPostsToAnOriginTheProxyRefusesFails() throws Exception {
        Session session = open(site.url("/posts-away"));

        session.click("#away");
        FetchFailedException refused = assertThrows(FetchFailedException.class, () -> session.waitFor(
                new SessionWait.Url(URI.create("http://refused.test/")), Duration.ofSeconds(20)));
        assertTrue(refused.reason().contains("403"), refused::reason);
        assertFalse(refused.reason().contains("refused.test"));
        assertThrows(FetchFailedException.class, session::page, "the session has stopped");
    }

    // dc's guard refuses the URL before a browser is asked; and were it to let it through, the proxy refuses it
    @Test
    void thatASessionAtAMetadataAddressIsNotOpened() {
        URI metadata = URI.create("http://169.254.169.254/latest/meta-data/");
        FetchFailedException guarded = assertThrows(FetchFailedException.class, () -> open(metadata));
        assertTrue(guarded.reason().contains("guard"), guarded::reason);
        assertFalse(guarded.reason().contains("169.254"), guarded::reason);

        FetchFailedException refused = assertThrows(FetchFailedException.class, () -> open(metadata,
                context(url -> true)));
        assertTrue(refused.reason().contains("403"), refused::reason);
        assertFalse(refused.reason().contains("169.254"), refused::reason);
    }

    @Test
    void thatAStepThatFindsNothingFailsWithoutNamingWhatItLookedFor() throws Exception {
        Session session = open(site.url("/login"));

        FetchFailedException hidden = assertThrows(FetchFailedException.class, () -> session.click("#hidden"));
        assertTrue(hidden.reason().contains("not shown"), hidden::reason);
        assertFalse(hidden.reason().contains("hidden"), hidden::reason);
        assertThrows(FetchFailedException.class, () -> session.click("#go"), "the session has stopped");
    }

    // the page and the cookies of the document a secret was typed into are not read, even after a wait on it matched:
    // its scripts copied the secret into it
    @Test
    void thatThePageTypedIntoIsNotRead() throws Exception {
        try (NativeSecret secret = NativeSecret.of(CANARY.getBytes(StandardCharsets.UTF_8), this::isTheSite)) {
            Session session = open(site.url("/login"));
            session.type("#pw", secret);
            assertTrue(session.waitFor(new SessionWait.Element("[data-copy]"), Duration.ofSeconds(10)),
                    "the page copied it");
            FetchFailedException page = assertThrows(FetchFailedException.class, session::page);
            assertFalse(page.reason().contains(CANARY), page::reason);
            session.close();

            Session other = open(site.url("/login"));
            other.type("#pw", secret);
            assertTrue(other.waitFor(new SessionWait.Text(CANARY.substring(0, 6)), Duration.ofSeconds(10)));
            assertThrows(FetchFailedException.class, () -> other.cookies(List.of(URI.create(site.origin()))));
        }
    }

    // a login's redirect is caught in the browser: the navigation to the redirect URI with the request's state is
    // paused by the one pattern of Fetch and failed there, so the site never gets the code; what the issuer's page's
    // scripts send to the redirect URI without the state is never paused or reported; what the person typed comes
    // back in no message; and the session gives no page and no cookies
    @Test
    void thatALoginsRedirectIsCaughtBeforeItLeavesTheBrowser() throws Exception {
        List<String> heard = Collections.synchronizedList(new ArrayList<>());
        SlotPool pool = new SlotPool(List.of(URI.create(ENDPOINT)), 1);
        URI redirect = site.url("/callback");
        try (HttpClient client = HttpClient.newHttpClient()) {
            try (Session session = ChromiumSession.open(pool, URI.create(EGRESS), client,
                    new SessionRequest(site.url("/idp"), Map.of(), new SessionRedirect(redirect, STATE)), context(),
                    heard::add);
                 NativeSecret secret = NativeSecret.of(CANARY.getBytes(StandardCharsets.UTF_8), this::isTheSite)) {
                session.type("#pw", secret);
                assertTrue(session.waitFor(new SessionWait.Element("#approve"), Duration.ofSeconds(10)));
                Thread.sleep(500);
                session.click("#approve");
                URI caught = session.waitForRedirect(Duration.ofSeconds(30)).orElseThrow();
                assertTrue(caught.getRawQuery().contains("code=the-code"), caught::toString);
                assertTrue(new SessionRedirect(redirect, STATE).isIt(caught));
                assertThrows(FetchFailedException.class, session::page);
            }
            assertTrue(received("/callback").stream().noneMatch(request -> request.query() != null
                    && request.query().contains("the-code")), "the code never leaves the browser");
            assertTrue(received("/callback").stream().anyMatch(request -> "fetched".equals(request.body())),
                    "the page's own requests to the redirect URI were not paused");
            synchronized (heard) {
                List<String> paused = heard.stream().filter(message -> message.contains("Fetch.requestPaused"))
                        .toList();
                assertEquals(1, paused.size(), "the navigation with the state alone is paused: " + paused);
                assertTrue(paused.getFirst().contains("state=" + STATE));
                for (String message : heard) {
                    assertFalse(message.contains(CANARY), "a message of the browser carries what was typed");
                }
            }
        }
    }

    // a secret goes only to the origins it may go to: asked of the top document's, and not read when it is not one; a
    // field that is none is not typed into, and neither failure names the selector
    @Test
    void thatASecretIsTypedOnlyWhereItMayGo() throws Exception {
        try (NativeSecret elsewhere = NativeSecret.of(CANARY.getBytes(StandardCharsets.UTF_8),
                origin -> origin.getHost().equals("elsewhere.test"));
             NativeSecret secret = NativeSecret.of(CANARY.getBytes(StandardCharsets.UTF_8), this::isTheSite)) {
            Session session = open(site.url("/login"));
            FetchFailedException refused = assertThrows(FetchFailedException.class,
                    () -> session.type("#pw", elsewhere));
            assertTrue(refused.reason().contains("may not go"), refused::reason);
            assertEquals(0, elsewhere.reads(), "the secret is not read");
            assertTrue(elsewhere.asked() > 0);
            assertThrows(FetchFailedException.class, session::page, "the session has stopped");
            session.close();

            Session other = open(site.url("/login"));
            FetchFailedException none = assertThrows(FetchFailedException.class,
                    () -> other.type("#secret-name-of-a-field", secret));
            assertFalse(none.reason().contains("secret-name"), none::reason);
            assertEquals(0, secret.reads(), "the secret is not read");
            assertTrue(received("/beacon").stream().noneMatch(request -> request.body().contains(CANARY)));
        }
    }

    // a page that moves the focus between the check and the typing gets the secret in the other field, as the browser
    // types into what has the focus: the check after the typing finds it and fails the step, and the page is not read
    @Test
    void thatAPageThatMovesTheFocusWhileASecretIsTypedFailsTheStep() throws Exception {
        try (NativeSecret secret = NativeSecret.of(CANARY.getBytes(StandardCharsets.UTF_8), this::isTheSite)) {
            Session session = open(site.url("/moves-focus"));
            FetchFailedException changed = assertThrows(FetchFailedException.class, () -> session.type("#pw", secret));
            assertTrue(changed.reason().contains("changed while a secret was typed"), changed::reason);
            assertFalse(changed.reason().contains(CANARY));
            assertEquals(1, secret.reads());
            assertThrows(FetchFailedException.class, session::page, "the session has stopped");
            session.close();
            long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
            while (received("/beacon").stream().noneMatch(request -> request.body().equals("other " + CANARY.length()))
                    && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }
            assertTrue(received("/beacon").stream().anyMatch(request -> request.body().equals("other "
                    + CANARY.length())), "the secret went to the field the page moved the focus to");
        }
    }

    // the secret, read from its file into native memory and typed into a page that copies it everywhere it can, is on
    // no part of the heap of the JVM that typed it: not in what the browser answered, not in the page or the cookies
    // it read after the login, and not in what was garbage
    @Test
    void thatTheTypedSecretIsNotOnTheHeap() throws Exception {
        HeapCanary canary = HeapCanary.create(folder, "typed.secret");
        HeapCanary.Run run = canary.run(TypingSubject.class, canary.file().toString(), ENDPOINT, EGRESS,
                site.url("/login").toString(), SITE_HOST, site.url("/overview").toString());
        run.assertClean();
        assertTrue(received("/beacon").stream().anyMatch(request -> request.body().equals(canary.value())),
                "the page was typed into, and copied what was typed");
        assertTrue(received("/submit").stream().anyMatch(request -> request.body().contains(canary.value())));
    }

    // the WebSocket of the browser, as its DevTools server names it now; null while it starts
    private static String browserWebSocket() {
        try (HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = client.send(HttpRequest.newBuilder(URI.create(ENDPOINT + "/json/version"))
                    .timeout(Duration.ofSeconds(2)).build(), HttpResponse.BodyHandlers.ofString());
            return answer.statusCode() == 200 ? JSON.readTree(answer.body()).path("webSocketDebuggerUrl").asText()
                    : null;
        } catch (IOException _) {
            return null;
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

}
