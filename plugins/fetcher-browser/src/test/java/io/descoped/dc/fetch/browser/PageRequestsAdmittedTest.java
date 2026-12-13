package io.descoped.dc.fetch.browser;

import io.descoped.dc.api.fetch.AdmissionRefusedException;
import io.descoped.dc.api.fetch.AdmittedRequest;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.RequestAdmission;
import io.descoped.dc.fetch.browser.simulator.ScriptedBrowser;
import io.descoped.dc.fetch.browser.simulator.ScriptedBrowser.Decision;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How the browser fetcher puts the requests of a page through dc's host limiter ({@link FetcherContext#admit}), with
 * a limiter the test plays, against the scripted browser of the tests and a site on this machine: each request waits
 * for its admission before it is sent, on a thread of its own, so a slow one holds up neither the others nor the page's
 * events; one refused is failed in the browser and the page renders without it; each answer is told, a block is
 * failed, a failed connection is told as one; a wait is bounded by the attempt's deadline; and every place is given
 * back before the fetch returns. What the real limiter does with them is held by the integration tests'
 * {@code BrowserLimitsTest}, on dc's engine.
 */
@Timeout(60)
class PageRequestsAdmittedTest {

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

    private Fetcher fetcher(Duration timeout, RequestAdmission admission) {
        Fetcher fetcher = new BrowserFetcherProvider().open(new FetcherContext(timeout, USER_AGENT, 1L << 20,
                url -> false, admission, Map.of(BrowserSettings.ENDPOINTS, browser.endpoint().toString())));
        opened.add(fetcher);
        return fetcher;
    }

    private FetchRequest request(String path, Map<String, Object> options) {
        return new FetchRequest("GET", site.url(path), Map.of("User-Agent", List.of(USER_AGENT)), new byte[0],
                options, 1);
    }

    private static String scripts(String... paths) {
        StringBuilder page = new StringBuilder("<html><head>");
        for (String path : paths) {
            page.append("<script src=\"").append(path).append("\"></script>");
        }
        return page.append("</head><body><p id=\"page\">page</p></body></html>").toString();
    }

    private List<Decision> decisions(String kind) {
        return browser.decisions().stream().filter(decision -> decision.kind().equals(kind)).toList();
    }

    @Test
    void thatEachRequestWaitsForItsAdmissionOnAThreadOfItsOwnAndIsGivenBack() throws Exception {
        site.answer("/", Site.Answer.html(scripts("/slow.js", "/quick.js")))
                .answer("/slow.js", Site.Answer.of("text/javascript", "1".getBytes(StandardCharsets.UTF_8)))
                .answer("/quick.js", Site.Answer.of("text/javascript", "2".getBytes(StandardCharsets.UTF_8)));
        Limiter limiter = new Limiter(path -> path.equals("/slow.js") ? Play.waits(Duration.ofMillis(700))
                : Play.ADMITS);
        Fetched fetched = fetcher(Duration.ofSeconds(10), limiter).fetch(request("/", Map.of()));

        assertEquals("true", fetched.details().get("rendered"));
        assertEquals("2", fetched.details().get("requests"));
        assertEquals("0", fetched.details().get("requests-refused"));
        assertEquals(List.of("/", "/quick.js", "/slow.js"), site.paths(), "the quick one did not wait for the slow"
                + " one: each waits on a thread of its own, and is sent once it is admitted");
        assertEquals(List.of("/slow.js", "/quick.js"), limiter.asked().stream().map(Asked::path).sorted(
                java.util.Comparator.reverseOrder()).toList());
        for (Asked asked : limiter.asked()) {
            assertEquals(site.url("/"), asked.page().url(), "admitted for the page dc gave the fetcher");
            assertEquals("GET", asked.method());
            assertEquals(200, asked.status(), "its answer is told");
            assertEquals(List.of("text/javascript"), asked.header("content-type"));
            assertTrue(asked.within().compareTo(Duration.ofSeconds(10)) < 0 && !asked.within().isNegative(),
                    "it waits at most what is left of the attempt's time");
        }
        assertEquals(List.of(true, true), decisions("answer").stream().map(Decision::continued).toList(),
                "the page has each answer once it is told");
    }

    @Test
    void thatARefusedRequestIsFailedAndThePageRendersWithoutIt() throws Exception {
        site.answer("/", Site.Answer.html(scripts("/a.js", "/b.js", "/c.js")))
                .answer("/a.js", Site.Answer.of("text/javascript", "1".getBytes(StandardCharsets.UTF_8)));
        Limiter limiter = new Limiter(path -> switch (path) {
            case "/b.js" -> Play.refuses(AdmissionRefusedException.Reason.BLOCKED);
            case "/c.js" -> Play.refuses(AdmissionRefusedException.Reason.BUDGET_SPENT);
            default -> Play.ADMITS;
        });
        Fetched fetched = fetcher(Duration.ofSeconds(10), limiter).fetch(request("/", Map.of()));

        assertEquals("true", fetched.details().get("rendered"), "the page renders with what it got");
        assertTrue(new String(fetched.bytes().orElseThrow(), StandardCharsets.UTF_8).contains("id=\"page\""));
        assertEquals("1", fetched.details().get("requests"));
        assertEquals("2", fetched.details().get("requests-refused"), "a refused request counts as refused");
        assertEquals(List.of("/", "/a.js"), site.paths(), "a refused request is never sent");
        assertEquals(List.of("/b.js", "/c.js"), decisions("request").stream().filter(decision -> !decision.continued())
                .map(decision -> URI.create(decision.url()).getPath()).sorted().toList());
    }

    @Test
    void thatABusyAnswerIsToldWithItsHeadersAndABlockIsFailed() throws Exception {
        site.answer("/", Site.Answer.html(scripts("/busy.js", "/blocked.js", "/counted.js")))
                .answer("/busy.js", new Site.Answer(429, Map.of("Retry-After", "3"), new byte[0]))
                .answer("/blocked.js", new Site.Answer(418, Map.of(), new byte[0]))
                .answer("/counted.js", Site.Answer.of("application/json",
                        "{\"cost\": 4}".getBytes(StandardCharsets.UTF_8)));
        Limiter limiter = new Limiter(path -> switch (path) {
            case "/blocked.js" -> Play.TAKES_FOR_A_BLOCK;
            case "/counted.js" -> Play.READS_BODY;
            default -> Play.ADMITS;
        });
        Fetched fetched = fetcher(Duration.ofSeconds(10), limiter).fetch(request("/", Map.of()));

        assertEquals("true", fetched.details().get("rendered"));
        Asked busy = limiter.asked("/busy.js");
        assertEquals(429, busy.status());
        assertEquals(List.of("3"), busy.header("retry-after"), "the limiter reads the Retry-After of the answer");
        assertEquals(418, limiter.asked("/blocked.js").status());
        assertEquals("{\"cost\": 4}", limiter.asked("/counted.js").body(), "the body is given when the limiter"
                + " reads it");
        assertNull(busy.body(), "and not when it does not");
        Map<String, Boolean> answers = new LinkedHashMap<>();
        decisions("answer").forEach(decision -> answers.put(URI.create(decision.url()).getPath(),
                decision.continued()));
        assertEquals(Map.of("/busy.js", true, "/blocked.js", false, "/counted.js", true), answers,
                "an answer the limiter takes for a block is failed; the page has the others");
    }

    @Test
    void thatAFailedConnectionIsToldAsOne() throws Exception {
        site.answer("/", Site.Answer.html(scripts("http://127.0.0.1:9/gone.js")));
        Limiter limiter = new Limiter(_ -> Play.ADMITS);
        Fetcher fetcher = new BrowserFetcherProvider().open(new FetcherContext(Duration.ofSeconds(10), USER_AGENT,
                1L << 20, url -> url.getPort() == 9, limiter,
                Map.of(BrowserSettings.ENDPOINTS, browser.endpoint().toString())));
        opened.add(fetcher);
        Fetched fetched = fetcher.fetch(request("/", Map.of()));

        assertEquals("true", fetched.details().get("rendered"));
        Asked gone = limiter.asked("/gone.js");
        assertTrue(gone.wasFailed(), "a connection that failed is told as one");
    }

    @Test
    void thatAWaitEndsWithThePageAndTakesNothing() throws Exception {
        site.answer("/", Site.Answer.html(scripts("/never.js")));
        CountDownLatch waiting = new CountDownLatch(1);
        Limiter limiter = new Limiter(_ -> Play.waitsUntilStopped(waiting));
        Fetcher fetcher = fetcher(Duration.ofSeconds(10), limiter);
        long start = System.nanoTime();
        Fetched fetched = fetcher.fetch(request("/", Map.of("wait", "load")));

        assertEquals("true", fetched.details().get("rendered"), "the page is taken at its load, its request waiting");
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(5)) < 0);
        assertTrue(waiting.await(5, TimeUnit.SECONDS), "the wait was on its way");
        assertTrue(limiter.stopped().await(5, TimeUnit.SECONDS), "the wait still on its way is stopped when the page"
                + " is taken");
        assertEquals(List.of("/"), site.paths(), "a request still waiting is never sent");
    }

    @Test
    void thatAWaitPastTheDeadlineFailsThePageThatNeedsIt() throws Exception {
        site.answer("/", Site.Answer.html(scripts("/never.js")));
        Limiter limiter = new Limiter(_ -> Play.waitsUntilStopped(new CountDownLatch(1)));
        Fetcher fetcher = fetcher(Duration.ofSeconds(2), limiter);
        long start = System.nanoTime();
        IOException late = assertThrows(IOException.class, () -> fetcher.fetch(request("/", Map.of())));

        assertTrue(late.getMessage().contains("networkidle"), late::getMessage);
        assertTrue(Duration.ofNanos(System.nanoTime() - start).compareTo(Duration.ofSeconds(2)) < 0,
                "the attempt ends at its own deadline, before dc's timeout");
        assertTrue(limiter.stopped().await(5, TimeUnit.SECONDS), "the wait is stopped");
        assertTrue(limiter.asked("/never.js").within().compareTo(Duration.ofSeconds(2)) < 0,
                "a wait is bounded by the attempt's deadline");
    }

    @Test
    void thatEveryPlaceIsGivenBackWhenThePageIsTakenBeforeTheAnswers() throws Exception {
        site.answer("/", Site.Answer.html(scripts("/late.js")))
                .answer("/late.js", Site.Answer.of("text/javascript", "1".getBytes(StandardCharsets.UTF_8)));
        Limiter limiter = new Limiter(_ -> Play.ADMITS);
        // the page is taken at its load; the script's answer may come after
        Fetched fetched = fetcher(Duration.ofSeconds(10), limiter).fetch(request("/", Map.of("wait", "load")));

        assertEquals("true", fetched.details().get("rendered"));
        for (Asked asked : limiter.asked()) {
            assertTrue(asked.givenBack(), "every request admitted is given back before the fetch returns");
        }
    }

    @Test
    void thatAnInterruptWhileAnAnswerIsReadForItsCostGivesThePlaceBack() throws Exception {
        site.answer("/", Site.Answer.html(scripts("/counted.js")))
                .answer("/counted.js", Site.Answer.of("application/json",
                        "{\"cost\": 4}".getBytes(StandardCharsets.UTF_8)));
        Limiter limiter = new Limiter(path -> path.equals("/counted.js") ? Play.READS_BODY : Play.ADMITS);
        CountDownLatch reading = browser.holdBodyReads();
        Fetcher fetcher = fetcher(Duration.ofSeconds(30), limiter);
        AtomicReference<Throwable> ended = new AtomicReference<>();
        Thread fetching = Thread.ofPlatform().start(() -> {
            try {
                fetcher.fetch(request("/", Map.of()));
            } catch (InterruptedException | IOException | RuntimeException e) {
                ended.set(e);
            }
        });
        assertTrue(reading.await(10, TimeUnit.SECONDS), "the page waits for the body of the answer");
        fetching.interrupt();
        fetching.join(10_000);

        assertTrue(!fetching.isAlive(), "the fetch ended at its interrupt");
        assertTrue(ended.get() instanceof InterruptedException, "it ended as an interrupt: " + ended.get());
        assertTrue(limiter.asked("/counted.js").givenBack(), "the place of the request is given back");
    }

    // what the limiter the test plays does with a request
    private record Play(Duration delay, AdmissionRefusedException.Reason refusal, boolean block, boolean readsBody,
                        CountDownLatch untilStopped) {

        static final Play ADMITS = new Play(Duration.ZERO, null, false, false, null);
        static final Play TAKES_FOR_A_BLOCK = new Play(Duration.ZERO, null, true, false, null);
        static final Play READS_BODY = new Play(Duration.ZERO, null, false, true, null);

        static Play waits(Duration delay) {
            return new Play(delay, null, false, false, null);
        }

        static Play refuses(AdmissionRefusedException.Reason reason) {
            return new Play(Duration.ZERO, reason, false, false, null);
        }

        static Play waitsUntilStopped(CountDownLatch waiting) {
            return new Play(Duration.ZERO, null, false, false, waiting);
        }
    }

    // a limiter the test plays, which keeps every request it was asked to admit
    private static final class Limiter implements RequestAdmission {

        private final Function<String, Play> plays;
        private final List<Asked> asked = new CopyOnWriteArrayList<>();
        private final CountDownLatch stopped = new CountDownLatch(1);

        Limiter(Function<String, Play> plays) {
            this.plays = plays;
        }

        @Override
        public AdmittedRequest admit(FetchRequest page, URI url, String method, Duration within)
                throws AdmissionRefusedException, InterruptedException {
            Play play = plays.apply(url.getPath());
            Asked request = new Asked(page, url, method, within, play);
            asked.add(request);
            if (play.untilStopped() != null) {
                play.untilStopped().countDown();
                try {
                    new CountDownLatch(1).await();
                } catch (InterruptedException e) {
                    stopped.countDown();
                    throw e;
                }
            }
            if (!play.delay().isZero()) {
                Thread.sleep(play.delay());
            }
            if (play.refusal() != null) {
                throw new AdmissionRefusedException(play.refusal(), "refused by the test");
            }
            return request;
        }

        List<Asked> asked() {
            return List.copyOf(asked);
        }

        Asked asked(String path) {
            return asked.stream().filter(request -> request.path().equals(path)).findFirst().orElseThrow();
        }

        CountDownLatch stopped() {
            return stopped;
        }
    }

    // a request the limiter was asked to admit, with what it was told
    private static final class Asked implements AdmittedRequest {

        private final FetchRequest page;
        private final URI url;
        private final String method;
        private final Duration within;
        private final Play play;
        private final Map<String, List<String>> headers = new ConcurrentHashMap<>();
        private volatile int status = -1;
        private volatile String body;
        private volatile boolean failed;
        private volatile boolean givenBack;

        Asked(FetchRequest page, URI url, String method, Duration within, Play play) {
            this.page = page;
            this.url = url;
            this.method = method;
            this.within = within;
            this.play = play;
        }

        @Override
        public boolean readsBody() {
            return play.readsBody();
        }

        @Override
        public boolean answered(int status, Map<String, List<String>> headers, byte[] body) {
            this.status = status;
            headers.forEach((name, values) -> this.headers.put(name.toLowerCase(java.util.Locale.ROOT), values));
            this.body = body == null ? null : new String(body, StandardCharsets.UTF_8);
            givenBack = true;
            return !play.block();
        }

        @Override
        public void failed() {
            failed = true;
            givenBack = true;
        }

        @Override
        public void close() {
            givenBack = true;
        }

        FetchRequest page() {
            return page;
        }

        String path() {
            return url.getPath();
        }

        String method() {
            return method;
        }

        Duration within() {
            return within;
        }

        int status() {
            return status;
        }

        List<String> header(String name) {
            return headers.get(name);
        }

        String body() {
            return body;
        }

        boolean wasFailed() {
            return failed;
        }

        boolean givenBack() {
            return givenBack;
        }
    }
}
