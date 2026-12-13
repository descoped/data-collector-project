package io.descoped.dc.fetch.browser.simulator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.undertow.Handlers;
import io.undertow.Undertow;
import io.undertow.websockets.core.AbstractReceiveListener;
import io.undertow.websockets.core.BufferedTextMessage;
import io.undertow.websockets.core.CloseMessage;
import io.undertow.websockets.core.WebSocketChannel;
import io.undertow.websockets.core.WebSockets;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A browser that speaks the part of the Chrome DevTools Protocol a fetcher of pages uses, as Lightpanda speaks it, over
 * a WebSocket on this machine: the tests of a browser fetcher run against it with no container. Each connection is a
 * browser of its own, with one page. It fetches what it is let fetch from the network with the JDK's client, follows no
 * redirect of a document and pauses every request, and every document's answer, for the client to decide
 * ({@code Fetch.requestPaused}), as Lightpanda does with {@code Fetch.enable}. It keeps what the client decided of each
 * request ({@link #decisions()}).
 * <p>
 * A page's script is written in its HTML, as elements the browser reads (no JavaScript runs):
 * <ul>
 *     <li>{@code <link rel="scripted-request" href="...">}: the page asks for the URL (a script), after
 *     {@code DOMContentLoaded}, and so is the {@code src} of a {@code <script src="...">}; the browser follows a
 *     redirect of such a request, and pauses each hop;</li>
 *     <li>{@code <link rel="scripted-navigate" href="...">}: the page navigates to the URL after {@code load}, before
 *     the network is idle, as a script that sets {@code location} or a {@code meta refresh} does;</li>
 *     <li>{@code <link rel="scripted-window" href="...">}: the page opens a window on the URL after {@code load};</li>
 *     <li>{@code <template data-scripted-render>...</template>}: what the page's script adds: its content is in the
 *     page after {@code load}, or after the milliseconds of {@code <meta name="scripted-render-after" content="...">};
 *     </li>
 *     <li>{@code <meta name="scripted-idle" content="never">}: the network of the page is never idle.</li>
 * </ul>
 * When the client's {@code Fetch.enable} pauses every answer (a pattern of the response stage with no resource type),
 * the answer to a request of the page is paused too, under an id of its own and the request's id in the network, as
 * Lightpanda pauses it: let through ({@code Fetch.continueResponse}) the page has it, and a redirect is followed then;
 * failed, the page has nothing. What the client did with each is kept as a decision of the kind {@code answer}.
 * <p>
 * The lifecycle events of a document are {@code init}, {@code DOMContentLoaded}, {@code load}, then
 * {@code networkAlmostIdle} and {@code networkIdle} when the page's requests are decided and answered. A navigation
 * the client fails turns the page into a page of the failure, as Lightpanda does. {@code DOM.querySelector} matches a
 * selector {@code #id} by an element's id and any other by the text of its tag, and nothing more.
 */
public final class ScriptedBrowser implements AutoCloseable {

    /**
     * The product the browser tells ({@code Browser.getVersion}).
     */
    public static final String PRODUCT = "ScriptedBrowser/1";

    /**
     * The id of the target of each connection, and of its main frame.
     */
    public static final String FRAME = "FID-1";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String SESSION = "SID-1";
    private static final String WINDOW = "FID-2";
    private static final Pattern LINK = Pattern.compile("<link rel=\"scripted-(request|navigate|window)\""
            + " href=\"([^\"]*)\">");
    private static final Pattern SCRIPT = Pattern.compile("<script src=\"([^\"]*)\">");
    private static final Pattern RENDER = Pattern.compile("<template data-scripted-render>(.*?)</template>",
            Pattern.DOTALL);
    private static final Pattern RENDER_AFTER = Pattern.compile("<meta name=\"scripted-render-after\""
            + " content=\"(\\d+)\">");
    // the headers the JDK's client sets itself and refuses from a caller
    private static final Set<String> RESTRICTED = Set.of("connection", "content-length", "expect", "host", "upgrade");

    private final Undertow server;
    private final int port;
    private final HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
            .connectTimeout(Duration.ofSeconds(5)).build();
    private final ExecutorService fetching = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicInteger open = new AtomicInteger();
    private final AtomicInteger connections = new AtomicInteger();
    private final List<Decision> decisions = Collections.synchronizedList(new ArrayList<>());
    private final List<Page> pages = Collections.synchronizedList(new ArrayList<>());
    // when set, a read of an answer's body is never answered, and the latch is counted down as it arrives
    private volatile CountDownLatch bodyReadHeld;

    /**
     * What a client decided of a request a page made.
     *
     * @param kind      {@code document} (the page's), {@code request} (of the page), {@code navigation} (the page's
     *                  of its main frame), {@code window} (another frame's document), or {@code answer} (the answer to
     *                  a request of the page, when answers are paused)
     * @param url       the URL
     * @param continued whether it was let through, or failed
     * @param headers   the headers it was let through with, by their names in lower case; empty when it failed
     */
    public record Decision(String kind, String url, boolean continued, Map<String, String> headers) {
    }

    private ScriptedBrowser(int maxConnections) {
        server = Undertow.builder().addHttpListener(0, "127.0.0.1")
                .setHandler(Handlers.websocket((_, channel) -> {
                    connections.incrementAndGet();
                    if (open.incrementAndGet() > maxConnections) {
                        open.decrementAndGet();
                        WebSockets.sendClose(1013, "too many connections", channel, null);
                        return;
                    }
                    Page page = new Page(channel);
                    pages.add(page);
                    // the connection's place is freed once: as its close is answered, or as it ends without one
                    AtomicBoolean placed = new AtomicBoolean(true);
                    Runnable free = () -> {
                        if (placed.compareAndSet(true, false)) {
                            open.decrementAndGet();
                        }
                    };
                    channel.addCloseTask(_ -> {
                        free.run();
                        page.closed();
                    });
                    channel.getReceiveSetter().set(new AbstractReceiveListener() {
                        @Override
                        protected long getMaxTextBufferSize() {
                            return 16L << 20;
                        }

                        // before the close is answered, as Lightpanda's page ends and frees its place as it answers
                        @Override
                        protected void onCloseMessage(CloseMessage message, WebSocketChannel from) {
                            free.run();
                        }

                        @Override
                        protected void onFullTextMessage(WebSocketChannel from, BufferedTextMessage message) {
                            page.command(message.getData());
                        }
                    });
                    channel.resumeReceives();
                })).build();
        server.start();
        port = ((InetSocketAddress) server.getListenerInfo().getFirst().getAddress()).getPort();
    }

    /**
     * Starts a browser that takes any number of connections.
     *
     * @return the browser, to close when the test is done
     */
    public static ScriptedBrowser start() {
        return new ScriptedBrowser(Integer.MAX_VALUE);
    }

    /**
     * Starts a browser that takes at most a number of connections at once, as Lightpanda with
     * {@code --cdp-max-connections}: one more is closed at once. A connection's place is free again once the browser
     * has answered its close, or once it ended without one.
     *
     * @param maxConnections the most connections open at once
     * @return the browser
     */
    public static ScriptedBrowser start(int maxConnections) {
        return new ScriptedBrowser(maxConnections);
    }

    /**
     * The endpoint a client connects to.
     *
     * @return the {@code ws} URL
     */
    public URI endpoint() {
        return URI.create("ws://127.0.0.1:" + port + "/");
    }

    /**
     * What the clients decided of the requests of the pages, in the order they decided.
     *
     * @return a copy
     */
    public List<Decision> decisions() {
        synchronized (decisions) {
            return List.copyOf(decisions);
        }
    }

    /**
     * The connections open now.
     *
     * @return the number
     */
    public int open() {
        return open.get();
    }

    /**
     * The connections made since the browser started, those it closed at once included.
     *
     * @return the number
     */
    public int connections() {
        return connections.get();
    }

    /**
     * Holds every read of an answer's body ({@code Fetch.getResponseBody}) from now on: it is never answered.
     *
     * @return a latch counted down when the first such read arrives
     */
    public CountDownLatch holdBodyReads() {
        CountDownLatch arrived = new CountDownLatch(1);
        bodyReadHeld = arrived;
        return arrived;
    }

    /**
     * The methods of the commands the clients sent, in the order they came, of every connection.
     *
     * @return a copy
     */
    public List<String> commands() {
        List<String> commands = new ArrayList<>();
        synchronized (pages) {
            pages.forEach(page -> commands.addAll(page.commands()));
        }
        return commands;
    }

    /**
     * Stops the browser and closes its connections.
     */
    @Override
    public void close() {
        server.stop();
        fetching.shutdownNow();
        client.shutdownNow();
    }

    // a request of the page the browser holds until the client decides
    private record Paused(String kind, String url, String resourceType, String frame, boolean response, int status,
                          Map<String, List<String>> headers, byte[] body) {
    }

    // one connection: one browser, one page; every state change on its own thread, in order
    private final class Page {

        private final WebSocketChannel channel;
        private final ExecutorService thread = Executors.newSingleThreadExecutor();
        private final List<String> commands = Collections.synchronizedList(new ArrayList<>());
        private final Map<String, Paused> paused = new LinkedHashMap<>();
        private int ids;
        private long navigateId = -1;
        private String url;
        private int status;
        private String html = "";
        private String rendered = "";
        private boolean idleNever;
        private int outstanding;
        private boolean loaded;
        private boolean navigating;
        private boolean closed;
        // whether the client pauses the answers to the page's requests too
        private boolean answersPaused;

        Page(WebSocketChannel channel) {
            this.channel = channel;
        }

        List<String> commands() {
            synchronized (commands) {
                return List.copyOf(commands);
            }
        }

        void closed() {
            thread.execute(() -> closed = true);
            thread.shutdown();
        }

        // a change of the page on its thread, unless the page was closed before
        private void later(Runnable change) {
            try {
                thread.execute(change);
            } catch (RejectedExecutionException _) {
                // the connection was closed: nothing of the page changes any more
            }
        }

        void command(String text) {
            later(() -> {
                try {
                    handle(JSON.readTree(text));
                } catch (IOException e) {
                    throw new IllegalStateException("not a command", e);
                }
            });
        }

        private void handle(JsonNode command) {
            long id = command.path("id").asLong();
            String method = command.path("method").asText();
            JsonNode params = command.path("params");
            commands.add(method);
            ObjectNode result = JSON.createObjectNode();
            switch (method) {
                case "Browser.getVersion" -> result.put("product", PRODUCT).put("protocolVersion", "1.3");
                case "Target.createTarget" -> result.put("targetId", FRAME);
                case "Target.attachToTarget" -> result.put("sessionId", SESSION);
                case "Target.closeTarget" -> result.put("success", true);
                case "Page.enable", "Page.setLifecycleEventsEnabled", "Network.enable" -> {
                    // nothing to do: every lifecycle event is told
                }
                case "Fetch.enable" -> {
                    // every request is paused; every answer too when a pattern of the response stage names no type
                    for (JsonNode pattern : params.path("patterns")) {
                        if ("Response".equals(pattern.path("requestStage").asText())
                                && !pattern.has("resourceType")) {
                            answersPaused = true;
                        }
                    }
                }
                case "Page.navigate" -> {
                    navigateId = id;
                    url = params.path("url").asText();
                    pause("document", url, "Document", FRAME, Map.of("User-Agent", List.of(PRODUCT), "Accept",
                            List.of("text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")));
                    return;
                }
                case "Fetch.continueRequest" -> proceed(params);
                case "Fetch.continueResponse" -> {
                    Paused answer = paused.remove(params.path("requestId").asText());
                    if (answer != null && answer.kind().equals("document")) {
                        render(answer);
                    } else if (answer != null) {
                        decisions.add(new Decision("answer", answer.url(), true, Map.of()));
                        follow(answer);
                    }
                }
                case "Fetch.failRequest" -> fail(params.path("requestId").asText());
                case "Fetch.getResponseBody" -> {
                    CountDownLatch held = bodyReadHeld;
                    if (held != null) {
                        held.countDown();
                        return;
                    }
                    Paused answer = paused.get(params.path("requestId").asText());
                    if (answer == null || !answer.response()) {
                        error(id, -32000, "Can only get response body on requests captured after headers received.");
                        return;
                    }
                    result.put("body", Base64.getEncoder().encodeToString(answer.body())).put("base64Encoded", true);
                }
                case "LP.dump" -> result.put("format", "html").put("content", rendered);
                case "LP.getPageStatus" -> result.put("url", url).put("httpStatus", status).put("jsErrors", 0)
                        .put("botChallenge", false);
                case "DOM.getDocument" -> result.putObject("root").put("nodeId", 1);
                case "DOM.querySelector" -> result.put("nodeId", matches(params.path("selector").asText()) ? 2 : 0);
                default -> {
                    error(id, -32601, "UnknownMethod");
                    return;
                }
            }
            answer(id, result);
        }

        private boolean matches(String selector) {
            if (selector.startsWith("#")) {
                return rendered.contains("id=\"" + selector.substring(1) + "\"");
            }
            return rendered.contains("<" + selector);
        }

        // a request paused at the request stage, the browser's own headers with it
        private void pause(String kind, String target, String resourceType, String frame,
                           Map<String, List<String>> headers) {
            String requestId = "INT-" + (++ids);
            paused.put(requestId, new Paused(kind, target, resourceType, frame, false, 0, Map.of(), new byte[0]));
            ObjectNode params = JSON.createObjectNode().put("requestId", requestId).put("networkId", requestId)
                    .put("frameId", frame)
                    .put("resourceType", resourceType);
            ObjectNode request = params.putObject("request").put("url", target).put("method", "GET");
            ObjectNode written = request.putObject("headers");
            headers.forEach((name, values) -> written.put(name, values.getFirst()));
            event("Fetch.requestPaused", params);
        }

        // a request let through: fetched from the network, its answer paused when it is the page's document
        private void proceed(JsonNode params) {
            String requestId = params.path("requestId").asText();
            Paused request = paused.remove(requestId);
            if (request == null) {
                return;
            }
            Map<String, String> headers = new LinkedHashMap<>();
            for (JsonNode header : params.path("headers")) {
                headers.put(header.path("name").asText().toLowerCase(Locale.ROOT), header.path("value").asText());
            }
            decisions.add(new Decision(request.kind(), request.url(), true, Map.copyOf(headers)));
            fetching.execute(() -> {
                HttpResponse<byte[]> response;
                try {
                    HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(request.url()))
                            .timeout(Duration.ofMinutes(2)).GET();
                    headers.forEach((name, value) -> {
                        if (!RESTRICTED.contains(name)) {
                            builder.header(name, value);
                        }
                    });
                    response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
                } catch (IOException | IllegalArgumentException _) {
                    later(() -> unanswered(requestId, request));
                    return;
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                    return;
                }
                HttpResponse<byte[]> answered = response;
                later(() -> answered(requestId, request, answered));
            });
        }

        private void unanswered(String asked, Paused request) {
            if (closed) {
                return;
            }
            if (!request.kind().equals("document") && answersPaused) {
                String answerId = "INT-" + (++ids);
                paused.put(answerId, new Paused(request.kind(), request.url(), request.resourceType(), request.frame(),
                        true, 0, Map.of(), new byte[0]));
                event("Fetch.requestPaused", JSON.createObjectNode().put("requestId", answerId).put("networkId", asked)
                        .put("frameId", request.frame()).put("resourceType", request.resourceType())
                        .put("responseErrorReason", "ConnectionFailed")
                        .set("request", JSON.createObjectNode().put("url", request.url())));
                return;
            }
            if (request.kind().equals("document")) {
                String requestId = "INT-" + (++ids);
                paused.put(requestId, new Paused(request.kind(), request.url(), "Document", FRAME, true, 0, Map.of(),
                        new byte[0]));
                event("Fetch.requestPaused", JSON.createObjectNode().put("requestId", requestId)
                        .put("frameId", FRAME).put("resourceType", "Document")
                        .put("responseErrorReason", "ConnectionFailed")
                        .set("request", JSON.createObjectNode().put("url", request.url())));
            } else {
                done();
            }
        }

        private void answered(String asked, Paused request, HttpResponse<byte[]> response) {
            if (closed) {
                return;
            }
            Map<String, List<String>> headers = new LinkedHashMap<>(response.headers().map());
            headers.remove(":status");
            if (!request.kind().equals("document")) {
                Paused answer = new Paused(request.kind(), request.url(), request.resourceType(), request.frame(),
                        true, response.statusCode(), headers, response.body());
                if (!answersPaused) {
                    follow(answer);
                    return;
                }
                // the answer paused under an id of its own, with its request's as its id in the network, as Lightpanda
                // pauses it
                String answerId = "INT-" + (++ids);
                paused.put(answerId, answer);
                ObjectNode params = JSON.createObjectNode().put("requestId", answerId).put("networkId", asked)
                        .put("frameId", request.frame())
                        .put("resourceType", request.resourceType()).put("responseStatusCode", response.statusCode());
                params.putObject("request").put("url", request.url());
                ArrayNode written = params.putArray("responseHeaders");
                headers.forEach((name, values) -> values.forEach(value -> written.addObject().put("name", name)
                        .put("value", value)));
                event("Fetch.requestPaused", params);
                return;
            }
            String requestId = "INT-" + (++ids);
            paused.put(requestId, new Paused(request.kind(), request.url(), "Document", FRAME, true,
                    response.statusCode(), headers, response.body()));
            ObjectNode params = JSON.createObjectNode().put("requestId", requestId).put("frameId", FRAME)
                    .put("resourceType", "Document").put("responseStatusCode", response.statusCode());
            params.putObject("request").put("url", request.url());
            ArrayNode written = params.putArray("responseHeaders");
            headers.forEach((name, values) -> values.forEach(value -> written.addObject().put("name", name)
                    .put("value", value)));
            event("Fetch.requestPaused", params);
        }

        // the answer to a request of the page, which the page has: a redirect is followed, and its hop paused
        private void follow(Paused answer) {
            String location = answer.headers().entrySet().stream()
                    .filter(header -> header.getKey().equalsIgnoreCase("location"))
                    .flatMap(header -> header.getValue().stream()).findFirst().orElse(null);
            if (answer.status() / 100 == 3 && location != null) {
                pause("request", URI.create(answer.url()).resolve(location).toString(), answer.resourceType(),
                        answer.frame(), Map.of("User-Agent", List.of(PRODUCT)));
                return;
            }
            done();
        }

        // a request, or an answer, the client failed
        private void fail(String requestId) {
            Paused request = paused.remove(requestId);
            if (request == null) {
                return;
            }
            if (!request.response()) {
                decisions.add(new Decision(request.kind(), request.url(), false, Map.of()));
            } else if (!request.kind().equals("document")) {
                decisions.add(new Decision("answer", request.url(), false, Map.of()));
            }
            switch (request.kind()) {
                case "document" -> answerNavigate(request.response() ? "net::ERR_ABORTED"
                        : "net::ERR_BLOCKED_BY_CLIENT");
                case "navigation" -> {
                    navigating = false;
                    html = "<html><head></head><body><h1>Navigation failed</h1><p>Reason: BlockedByClient</p>"
                            + "</body></html>";
                    rendered = html;
                    lifecycle("init", "LID-3");
                    lifecycle("DOMContentLoaded", "LID-3");
                    lifecycle("load", "LID-3");
                    idle();
                }
                default -> done();
            }
        }

        // the document's answer let through: the page is parsed, its script runs, and its lifecycle is told
        private void render(Paused answer) {
            status = answer.status();
            html = new String(answer.body(), StandardCharsets.UTF_8);
            Matcher render = RENDER.matcher(html);
            rendered = render.replaceAll("");
            answerNavigate(null);
            idleNever = html.contains("<meta name=\"scripted-idle\" content=\"never\">");
            lifecycle("init", "LID-2");
            lifecycle("DOMContentLoaded", "LID-2");
            List<String> requests = new ArrayList<>();
            String navigation = null;
            String window = null;
            Matcher links = LINK.matcher(html);
            while (links.find()) {
                String target = URI.create(url).resolve(links.group(2)).toString();
                switch (links.group(1)) {
                    case "request" -> requests.add(target);
                    case "navigate" -> navigation = target;
                    default -> window = target;
                }
            }
            Matcher scripts = SCRIPT.matcher(html);
            while (scripts.find()) {
                requests.add(URI.create(url).resolve(scripts.group(1)).toString());
            }
            for (String target : requests) {
                outstanding++;
                pause("request", target, "Script", FRAME, Map.of("User-Agent", List.of(PRODUCT), "Referer",
                        List.of(url)));
            }
            Matcher after = RENDER_AFTER.matcher(html);
            long renderAfter = after.find() ? Long.parseLong(after.group(1)) : 0;
            String full = RENDER.matcher(html).replaceAll("$1");
            if (renderAfter == 0) {
                rendered = full;
            } else {
                Thread.ofVirtual().start(() -> {
                    try {
                        TimeUnit.MILLISECONDS.sleep(renderAfter);
                        later(() -> rendered = full);
                    } catch (InterruptedException _) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            lifecycle("load", "LID-2");
            loaded = true;
            if (window != null) {
                outstanding++;
                pause("window", window, "Document", WINDOW, Map.of("User-Agent", List.of(PRODUCT)));
            }
            if (navigation != null) {
                navigating = true;
                pause("navigation", navigation, "Document", FRAME, Map.of("User-Agent", List.of(PRODUCT),
                        "Referer", List.of(url)));
            }
            idle();
        }

        // a request of the page answered or failed: the network may be idle now
        private void done() {
            outstanding--;
            idle();
        }

        private void idle() {
            if (loaded && outstanding <= 0 && !navigating && !idleNever) {
                lifecycle("networkAlmostIdle", "LID-2");
                lifecycle("networkIdle", "LID-2");
            }
        }

        private void answerNavigate(String errorText) {
            if (navigateId < 0) {
                return;
            }
            ObjectNode result = JSON.createObjectNode().put("frameId", FRAME).put("loaderId", "LID-2");
            if (errorText != null) {
                result.put("errorText", errorText);
            }
            answer(navigateId, result);
            navigateId = -1;
        }

        private void lifecycle(String name, String loader) {
            event("Page.lifecycleEvent", JSON.createObjectNode().put("frameId", FRAME).put("loaderId", loader)
                    .put("name", name).put("timestamp", System.nanoTime() / 1000));
        }

        private void answer(long id, ObjectNode result) {
            ObjectNode message = JSON.createObjectNode().put("id", id);
            message.set("result", result);
            message.put("sessionId", SESSION);
            send(message);
        }

        private void error(long id, int code, String text) {
            ObjectNode message = JSON.createObjectNode().put("id", id);
            message.putObject("error").put("code", code).put("message", text);
            send(message);
        }

        private void event(String method, ObjectNode params) {
            ObjectNode message = JSON.createObjectNode().put("method", method);
            message.set("params", params);
            message.put("sessionId", SESSION);
            send(message);
        }

        private void send(ObjectNode message) {
            if (closed) {
                return;
            }
            try {
                WebSockets.sendTextBlocking(message.toString(), channel);
            } catch (IOException _) {
                closed = true;
            }
        }
    }
}
