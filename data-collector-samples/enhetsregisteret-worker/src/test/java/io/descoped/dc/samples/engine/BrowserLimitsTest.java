package io.descoped.dc.samples.engine;

import com.sun.net.httpserver.HttpServer;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerSeams;
import io.descoped.dc.fetcher.browser.simulator.ScriptedBrowser;
import io.descoped.dc.samples.ExampleSpecifications;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The requests a page makes of its own, as the {@code browser} fetcher renders it in the scripted browser of the
 * tests ({@link ScriptedBrowser}), count against the limiter of their host as dc's own requests do: through the text
 * of a specification on dc's engine, and what a caller sees (the requests the site got, and when; the stream; how the
 * run ended; the places given back). A page's scripts run under the place the page holds at its host, so
 * {@code at most 1 at once} still renders it; they are spaced by {@code at most n per second}; they spend the units of
 * a budget; a {@code 429} with {@code Retry-After} to one pauses the host for the next page; and a block met by one
 * fails the rest, while the page renders.
 */
@Timeout(120)
class BrowserLimitsTest {

    static final String TOPIC = "pages";

    private ScriptedBrowser browser;
    private HttpServer server;
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final List<Received> received = new CopyOnWriteArrayList<>();
    // the positions the last run stored
    private List<String> stored = List.of();

    // what the site answers a path with
    private record Answer(int status, Map<String, String> headers, String body) {

        static Answer of(String type, String body) {
            return new Answer(200, Map.of("Content-Type", type), body);
        }
    }

    // a request the site got, and when
    private record Received(String path, long atNanos) {
    }

    @BeforeEach
    void start() throws IOException {
        WorkerSeams.clearSharedHosts();
        browser = ScriptedBrowser.start();
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            received.add(new Received(path, System.nanoTime()));
            Answer answer = answers.getOrDefault(path, new Answer(404, Map.of(), ""));
            byte[] body = answer.body().getBytes(StandardCharsets.UTF_8);
            answer.headers().forEach((name, value) -> exchange.getResponseHeaders().add(name, value));
            exchange.sendResponseHeaders(answer.status(), body.length == 0 ? -1 : body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
        browser.close();
        WorkerSeams.clearSharedHosts();
    }

    private String origin() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    // the pages a run renders, in order: the list is dc's own request, each page the browser's
    private void pages(String... paths) {
        StringBuilder list = new StringBuilder("{\"pages\": [");
        for (int i = 0; i < paths.length; i++) {
            list.append(i == 0 ? "" : ", ").append("{\"id\": \"").append(i + 1).append("\", \"path\": \"")
                    .append(paths[i]).append("\"}");
        }
        answers.put("/pages.json", Answer.of("application/json", list.append("]}").toString()));
    }

    // a page whose script asks for the paths
    private void page(String path, String... scripts) {
        StringBuilder page = new StringBuilder("<html><head>");
        for (String script : scripts) {
            page.append("<script src=\"").append(script).append("\"></script>");
        }
        answers.put(path, Answer.of("text/html", page.append("</head><body><p>").append(path)
                .append("</p></body></html>").toString()));
    }

    private void script(String path) {
        answers.put(path, Answer.of("text/javascript", "1"));
    }

    private String text(String limits) {
        return """
                specification PAGES "Pages a browser renders" {
                  uses api 1, jq 1, browser 1
                  topic "pages"

                  source "%s" {
                    limits {
                %s
                    }
                  }

                  get pages "/pages.json" {
                    items jq '.pages[]' key jq '.id' {
                      call page(path = jq '.path')
                    }
                  }

                  get page(path) "${path}" {
                    fetch with browser()
                    store page
                  }
                }
                """.formatted(origin(), limits.lines().map(line -> "      " + line)
                .reduce((a, b) -> a + "\n" + b).orElse(""));
    }

    // runs the text on a store in memory, one item at a time, with the host limiters the test reads; what it threw
    private Throwable run(String text, Map<String, String> settings) throws Exception {
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.browser.endpoints", browser.endpoint().toString());
        configuration.put("data.collector.worker.threads", "1");
        configuration.put("data.collector.http.request.timeout.seconds", "20");
        configuration.putAll(settings);
        Throwable failure = null;
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            try {
                Worker.newBuilder()
                        .specification(ExampleSpecifications.read("pages.dc", text))
                        .configuration(configuration)
                        .contentStore(store)
                        .keepContentStoreOpenOnWorkerCompletion(true)
                        .shareHostLimits()
                        .build()
                        .run();
            } catch (RuntimeException e) {
                failure = e;
            }
            stored = StreamSnapshot.read(store, TOPIC).lines().filter(line -> line.startsWith("position ")).toList();
        }
        assertEquals(List.of(), WorkerSeams.hostsLeft(), "every place a page's request took is given back");
        return failure;
    }

    private List<String> paths() {
        return received.stream().map(Received::path).toList();
    }

    private Received first(String path) {
        return received.stream().filter(request -> request.path().equals(path)).findFirst().orElseThrow(() ->
                new AssertionError("the site got no request for " + path + ": " + paths()));
    }

    @Test
    void thatTheTextIsChecked() {
        assertEquals(List.of(), SpecificationCheck.of(ExampleSpecifications.read("pages.dc", text("at most 1 at once")))
                .diagnostics().stream().filter(diagnostic -> diagnostic.severity() == Diagnostic.Severity.ERROR)
                .map(Diagnostic::code).toList());
    }

    // the page holds the one place of its host while it renders: its scripts, to the same host, run under it, and
    // never wait for it
    @Test
    void thatAPageRendersUnderTheOnePlaceOfItsHost() throws Exception {
        pages("/one", "/two");
        page("/one", "/a.js", "/b.js", "/c.js");
        page("/two", "/d.js");
        List.of("/a.js", "/b.js", "/c.js", "/d.js").forEach(this::script);

        assertNull(run(text("at most 1 at once"), Map.of()));
        assertEquals(2, stored.size(), "both pages are stored");
        assertEquals(List.of("/a.js", "/b.js", "/c.js", "/d.js", "/one", "/pages.json", "/two"),
                paths().stream().sorted().toList());
        assertTrue(first("/two").atNanos() > first("/c.js").atNanos(), "the next page waits for the place");
    }

    // at most two a second: every request to the host, the page's and its scripts', at least half a second apart
    @Test
    void thatAPagesRequestsAreSpaced() throws Exception {
        pages("/one");
        page("/one", "/a.js", "/b.js", "/c.js");
        List.of("/a.js", "/b.js", "/c.js").forEach(this::script);

        assertNull(run(text("at most 2 per second"), Map.of()));
        assertEquals(1, stored.size());
        List<Received> page = received.stream().filter(request -> !request.path().equals("/pages.json")).toList();
        assertEquals(4, page.size(), paths()::toString);
        for (int i = 1; i < page.size(); i++) {
            long gap = page.get(i).atNanos() - page.get(i - 1).atNanos();
            assertTrue(gap >= Duration.ofMillis(400).toNanos(), "the requests of a page are spaced: "
                    + Duration.ofNanos(gap).toMillis() + " ms between " + page.get(i - 1).path() + " and "
                    + page.get(i).path());
        }
    }

    // a budget of one unit a second, with a script that costs its whole minute: the list, each page and the cheap
    // script spend a unit each, in turn; the dear script would wait past the budget's wait, is never sent, and its
    // page renders without it
    @Test
    void thatAPagesRequestsSpendTheBudget() throws Exception {
        pages("/one", "/two");
        page("/one", "/a.js");
        page("/two", "/dear.js");
        List.of("/a.js", "/dear.js").forEach(this::script);

        assertNull(run(text("""
                budget 60 per 1m
                cost 60 for "/dear.js\""""), Map.of("data.collector.limits.budget-wait", "PT2S")));
        assertEquals(2, stored.size(), "both pages are stored, the second without the script it had no units for");
        assertEquals(List.of("/pages.json", "/one", "/a.js", "/two"), paths());
        long spent = first("/a.js").atNanos() - first("/one").atNanos();
        assertTrue(spent >= Duration.ofMillis(700).toNanos(), "the script waits for its unit as the page did: "
                + Duration.ofNanos(spent).toMillis() + " ms");
    }

    // a script answered 429 with Retry-After: the host is paused, and the next page starts after it
    @Test
    void thatABusyScriptPausesTheHostForTheNextPage() throws Exception {
        pages("/one", "/two");
        page("/one", "/busy.js");
        page("/two");
        answers.put("/busy.js", new Answer(429, Map.of("Retry-After", "2"), ""));

        assertNull(run(text("at most 1 at once"), Map.of()));
        assertEquals(2, stored.size());
        long paused = first("/two").atNanos() - first("/busy.js").atNanos();
        assertTrue(paused >= Duration.ofMillis(1800).toNanos(), "the next page waits out the pause: "
                + Duration.ofNanos(paused).toMillis() + " ms");
    }

    // two scripts answered with a status the text calls a block, one a second: the first sent blocks the host, the
    // other is never sent, and the page renders
    @Test
    void thatABlockMetByAScriptFailsTheOthersAndThePageRenders() throws Exception {
        pages("/one");
        page("/one", "/blocked.js", "/also-blocked.js");
        answers.put("/blocked.js", new Answer(418, Map.of(), ""));
        answers.put("/also-blocked.js", new Answer(418, Map.of(), ""));

        assertNull(run(text("""
                at most 1 per second
                blocked when status 418"""), Map.of()));
        assertEquals(1, stored.size(), "the page renders without its scripts");
        assertEquals(List.of("/pages.json", "/one"), paths().subList(0, 2));
        assertEquals(1, paths().stream().filter(path -> path.endsWith(".js")).count(),
                "the script after the block is never sent: " + paths());
    }

    // a budget of one unit a second, and scripts whose cost their answers tell: one by the items it lists (1 plus 1
    // for each of its four), one by a number (4). Each costs what its answer told, so the page after it waits for
    // those units, not for the one each was charged before it started
    @Test
    void thatAScriptsCostIsReadFromItsAnswer() throws Exception {
        pages("/one", "/two", "/three");
        page("/one", "/listed.js");
        page("/two", "/told.js");
        page("/three");
        answers.put("/listed.js", Answer.of("application/json", "{\"items\": [1, 2, 3, 4]}"));
        answers.put("/told.js", Answer.of("application/json", "{\"cost\": 4}"));

        assertNull(run(text("""
                budget 60 per 1m
                cost 1 plus 1 per item jq '.items[]' for "/listed.js"
                cost 1 or jq '.cost' for "/told.js\""""), Map.of("data.collector.limits.budget-wait", "PT10S")));
        assertEquals(3, stored.size());
        assertEquals(List.of("/pages.json", "/one", "/listed.js", "/two", "/told.js", "/three"), paths());
        long listed = first("/two").atNanos() - first("/listed.js").atNanos();
        assertTrue(listed >= Duration.ofMillis(3500).toNanos(), "the next page waits for the units the items cost: "
                + Duration.ofNanos(listed).toMillis() + " ms");
        long told = first("/three").atNanos() - first("/told.js").atNanos();
        assertTrue(told >= Duration.ofMillis(2500).toNanos(), "the next page waits for the units the answer told: "
                + Duration.ofNanos(told).toMillis() + " ms");
    }

    // twelve a minute, one every five seconds, and two seconds for a page: the page's script would start after the
    // page's time is up, so it is never sent, and the page renders without it
    @Test
    void thatAScriptThatWouldStartAfterThePagesTimeIsNotSent() throws Exception {
        pages("/one");
        page("/one", "/late.js");
        script("/late.js");

        assertNull(run(text("at most 12 per minute"), Map.of("data.collector.http.request.timeout.seconds", "2")));
        assertEquals(1, stored.size(), "the page renders without its script");
        assertEquals(List.of("/pages.json", "/one"), paths());
    }

    // a script of another host the text writes, where nothing listens: its failed connection is told to that host's
    // limiter and its place given back (run asserts it), and the page renders without it
    @Test
    void thatAScriptWhoseConnectionFailsGivesItsPlaceBack() throws Exception {
        int closed;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closed = socket.getLocalPort();
        }
        String nowhere = "http://localhost:" + closed;
        pages("/one");
        page("/one", nowhere + "/a.js");

        String text = text("at most 1 at once").replace("\n  }\n\n  get pages", "\n    limits for \"" + nowhere
                + "\" {\n      at most 1 at once\n    }\n  }\n\n  get pages");
        assertTrue(text.contains("limits for"), text);
        assertNull(run(text, Map.of()));
        assertEquals(1, stored.size(), "the page renders without its script");
        assertEquals(List.of("/pages.json", "/one"), paths());
    }

    // a script that names the other host the text writes takes a place there, and gives it back
    @Test
    void thatAScriptOfAnotherHostTakesAPlaceThere() throws Exception {
        pages("/one");
        String other = "http://localhost:" + server.getAddress().getPort();
        page("/one", other + "/a.js");
        script("/a.js");

        String text = text("at most 1 at once").replace("\n  }\n\n  get pages", "\n    limits for \"" + other
                + "\" {\n      at most 1 at once\n    }\n  }\n\n  get pages");
        assertTrue(text.contains("limits for"), text);
        assertNull(run(text, Map.of()));
        assertEquals(1, stored.size());
        assertEquals(List.of("/pages.json", "/one", "/a.js"), paths());
    }
}
