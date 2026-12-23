package io.descoped.dc.fetch.browser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.fetch.AdmissionRefusedException;
import io.descoped.dc.api.fetch.AdmittedRequest;
import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchFailedException;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.FetcherContext;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * The rendering of one page in a browser of its own, over one connection: a target and its session, the lifecycle
 * events of its frames, and every request the page makes paused before it is sent ({@code Fetch.enable}, the request
 * stage), and every answer paused too (the response stage). What holds:
 * <ul>
 *     <li><b>The document.</b> The first request of the main frame is the page's: it is sent with the request's headers
 *     (and the browser's own where the request sets none), and no other request gets them. Its answer decides: a
 *     redirect ({@code 301}, {@code 302}, {@code 303}, {@code 307}, {@code 308} with a {@code Location}) is given as
 *     the answer, unfollowed, for dc to follow; a success that is HTML is rendered; any other answer is given as the
 *     source gave it, its body unrendered. The browser follows nothing of the document.</li>
 *     <li><b>A navigation of the page</b>, by a script or a {@code meta refresh}, is stopped: the page is taken as it
 *     stands, before the navigation, and it says so ({@code navigation: blocked}); its URL is always the request's. A
 *     document of another frame or window (an {@code iframe}, {@code window.open}) is never loaded. Every refusal
 *     waits for the browser's answer, so what the fetch reports the browser has done when it returns; a navigation
 *     the page starts after it was taken is never made, as nothing is let through without the fetch and the caller
 *     closes the connection.</li>
 *     <li><b>A request of the page</b> (a script, a {@code fetch}, each hop of its redirects) goes only where dc's
 *     guard lets it ({@link FetcherContext#mayReach}), or to the page's own origin, which dc reached already; it has
 *     dc's {@code User-Agent} and none of the request's headers; past {@code data.collector.browser.page-requests} of
 *     them, the rest are refused. Each is counted ({@code requests}, {@code requests-refused}).</li>
 *     <li><b>The host limiter.</b> A request of the page that may go is sent only once dc's limiter of its host
 *     admits it ({@link FetcherContext#admit}), as dc's own requests are: under the place the page holds at its own
 *     host, or with a place of the other host, never past the deadline. Each waits on a virtual thread of its own, so
 *     the page's events go on meanwhile; the thread puts its end among them ({@link Cdp#wake}), and the request is
 *     let through, or failed when the limiter refused it (a block, a budget spent, a start past the deadline), which
 *     counts it refused; the page renders without it. Its answer, paused, is told to the limiter (its status and
 *     headers, its body when a cost line reads it) before the page reads it; one the limiter takes for a block is
 *     failed instead, and a failed connection is told as one. When the page is taken, every wait still on its way is
 *     stopped and every request let through whose answer was not seen gives its place back, before the fetch
 *     returns.</li>
 *     <li><b>Size and time.</b> The rendered page, or the body given unrendered, is at most the most of a body, or the
 *     fetch fails with a {@link BodyTooLargeException}; everything happens before the deadline, or the fetch fails,
 *     and the caller closes the connection, so the browser drops the page and the slot is free.</li>
 * </ul>
 * No credential of dc's is given to the browser: no login, no signer, no secret header reaches a fetcher, and the
 * browser's own challenge for one ({@code Fetch.authRequired}) is not asked for.
 */
final class PageFetch {

    private static final Set<Integer> REDIRECTS = Set.of(301, 302, 303, 307, 308);
    private static final Set<String> HTML = Set.of("text/html", "application/xhtml+xml");
    // the headers of an answer that do not describe the body given: the browser decoded it, or rendered it
    private static final Set<String> OF_THE_TRANSFER = Set.of("content-length", "content-encoding",
            "transfer-encoding");
    private static final String RENDERED_TYPE = "text/html; charset=utf-8";
    private static final String USER_AGENT = "User-Agent";
    private static final String REQUEST_ID = "requestId";
    private static final String HEADERS = "headers";
    private static final String CONTENT_TYPE = "content-type";
    private static final String RESPONSE_ERROR_REASON = "responseErrorReason";
    private static final String RESPONSE_STATUS_CODE = "responseStatusCode";
    private static final String FRAME_ID = "frameId";
    private static final String NODE_ID = "nodeId";
    private static final String VALUE = "value";
    private static final long POLL = TimeUnit.MILLISECONDS.toNanos(100);
    // what is left out of an error the browser names: all but letters, digits, '_', ':', '.' and '-'
    private static final String NOT_A_NAME = "[^A-Za-z0-9_:.-]";
    // the event a thread that waited for the limiter puts among the browser's
    private static final String ADMITTED = "dc.admitted";
    // the errors of an answer that say its connection failed or timed out, which the limiter reads as a busy host
    private static final Set<String> CONNECTION_FAILED = Set.of("TimedOut", "ConnectionClosed", "ConnectionReset",
            "ConnectionRefused", "ConnectionAborted", "ConnectionFailed");
    // the most a fetch waits, when it returns, for the waits it stopped to end
    private static final long STOPPING = TimeUnit.MILLISECONDS.toNanos(500);

    private final Cdp cdp;
    private final FetchRequest request;
    private final FetcherContext context;
    private final int pageRequests;
    private final Wait wait;
    private final String selector;
    private final long deadline;
    private final String origin;
    private String frame;
    private String session;
    // the stages of the document: its request seen, its HTML answer let through to be rendered, and its new document's
    // first lifecycle event seen
    private boolean asked;
    private boolean committed;
    private boolean started;
    private boolean loaded;
    private long nextLook;
    private int status;
    private Map<String, List<String>> headers = Map.of();
    private int requests;
    private int refused;
    // the requests of the page waiting for the limiter, by the id of their pause, and those it let through whose
    // answers are not seen, by their id in the network; both on the thread of the page alone
    private final Map<String, Waiting> waiting = new HashMap<>();
    private final Map<String, AdmittedRequest> sent = new HashMap<>();
    private boolean navigationBlocked;
    private String browser;
    private Fetched result;

    PageFetch(Cdp cdp, FetchRequest request, FetcherContext context, int pageRequests, Wait wait, String selector,
              long deadline) {
        this.cdp = cdp;
        this.request = request;
        this.context = context;
        this.pageRequests = pageRequests;
        this.wait = wait;
        this.selector = selector;
        this.deadline = deadline;
        this.origin = origin(request.url());
    }

    /**
     * Renders the page.
     *
     * @return what was fetched
     * @throws IOException          when the browser cannot load it, refuses a command, or the deadline passes
     * @throws InterruptedException when the thread is interrupted
     */
    Fetched run() throws IOException, InterruptedException {
        browser = version();
        frame = cdp.call("Target.createTarget", Cdp.params().put("url", "about:blank"), null, deadline)
                .path("targetId").asText();
        session = cdp.call("Target.attachToTarget", Cdp.params().put("targetId", frame).put("flatten", true), null,
                deadline).path("sessionId").asText();
        cdp.call("Page.enable", Cdp.params(), session, deadline);
        cdp.call("Page.setLifecycleEventsEnabled", Cdp.params().put("enabled", true), session, deadline);
        ObjectNode interception = Cdp.params();
        ArrayNode patterns = interception.putArray("patterns");
        patterns.addObject().put("urlPattern", "*").put("requestStage", "Request");
        patterns.addObject().put("urlPattern", "*").put("requestStage", "Response");
        cdp.call("Fetch.enable", interception, session, deadline);
        CompletableFuture<JsonNode> navigated = cdp.send("Page.navigate", Cdp.params().put("url",
                request.url().toString()), session);
        try {
            while (result == null) {
                long now = System.nanoTime();
                if (now - deadline >= 0) {
                    throw new FetchFailedException(late());
                }
                JsonNode event = cdp.event(loaded && selector != null ? Math.min(deadline, nextLook) : deadline);
                if (event != null) {
                    handle(event);
                }
                if (result == null && !asked && navigated.isDone()) {
                    notLoaded(navigated);
                }
                if (result == null && loaded && selector != null && System.nanoTime() - nextLook >= 0) {
                    lookForTheSelector();
                }
            }
            return result;
        } finally {
            giveBack();
        }
    }

    // every wait for the limiter still on its way stopped, and every place a request of the page holds given back,
    // however the fetch ends: a wait that ends after it gives back what it took itself. The waits are joined for a
    // while only, so one that ends later may give back after the fetch returned, even after the run left its hosts:
    // dc's limiter takes that (RunLimits: the gate it entered asks nothing of a run gone and is not dropped while the
    // request is out, and a run that left joins no host again, so a late wait is refused there), as GateTest's
    // thatARequestOfAFetchersOwnThatEndsAfterItsRunLeftGivesBackSafely holds
    private void giveBack() {
        long until = System.nanoTime() + STOPPING;
        waiting.values().forEach(Waiting::stop);
        sent.values().forEach(AdmittedRequest::close);
        sent.clear();
        for (Waiting stopped : waiting.values()) {
            if (!joined(stopped, until)) {
                break;
            }
        }
        waiting.clear();
    }

    // waits for the thread of a stopped request until the time is up: false when it is, or the wait was interrupted
    private static boolean joined(Waiting stopped, long until) {
        long left = until - System.nanoTime();
        try {
            return left > 0 && stopped.thread.join(Duration.ofNanos(left));
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    // the browser and its version, as it tells them; nothing when it does not
    private String version() throws IOException, InterruptedException {
        try {
            String product = cdp.call("Browser.getVersion", Cdp.params(), null, deadline).path("product").asText("");
            return product.isEmpty() ? null : printable(product, "[^A-Za-z0-9_./ -]");
        } catch (Cdp.Refused _) {
            return null;
        }
    }

    // a navigation that ended before the browser asked for the document: the URL could not be loaded
    private void notLoaded(CompletableFuture<JsonNode> navigated) throws IOException, InterruptedException {
        JsonNode answer = Cdp.result("Page.navigate", navigated, deadline);
        String error = answer.path("errorText").asText("");
        if (!error.isEmpty()) {
            throw new FetchFailedException("The browser could not load the page: " + printable(error, NOT_A_NAME));
        }
    }

    private String late() {
        if (!committed) {
            return "The browser did not receive the page's response within the attempt's timeout";
        }
        if (!loaded) {
            return "The page did not reach " + wait.written() + " within the attempt's timeout";
        }
        return "The page did not match the selector within the attempt's timeout";
    }

    private void handle(JsonNode event) throws IOException, InterruptedException {
        JsonNode params = event.path("params");
        switch (event.path("method").asText()) {
            case "Fetch.requestPaused" -> {
                if (params.has(RESPONSE_STATUS_CODE) || params.has(RESPONSE_ERROR_REASON)) {
                    answered(params);
                } else {
                    asked(params);
                }
            }
            case "Page.lifecycleEvent" -> lifecycle(params);
            case ADMITTED -> admitted(params.path(REQUEST_ID).asText());
            default -> {
                // the other events say nothing the fetch needs
            }
        }
    }

    // a lifecycle event of the main frame's new document, once its answer was let through: its first is init
    private void lifecycle(JsonNode params) throws IOException, InterruptedException {
        if (!committed || loaded || !frame.equals(params.path(FRAME_ID).asText())) {
            return;
        }
        String name = params.path("name").asText();
        if ("init".equals(name)) {
            started = true;
        } else if (started && wait.event().equals(name)) {
            loaded = true;
            nextLook = System.nanoTime();
            if (selector == null) {
                result = rendered();
            }
        }
    }

    // a request the page makes, paused before it is sent
    private void asked(JsonNode params) throws IOException, InterruptedException {
        String id = params.path(REQUEST_ID).asText();
        JsonNode requested = params.path("request");
        AdmittedRequest unseen = sent.remove(network(params, id));
        if (unseen != null) {
            // a browser that follows a redirect without pausing its answer: the hop before it ended unseen
            unseen.close();
        }
        boolean document = "Document".equals(params.path("resourceType").asText());
        boolean mainFrame = frame.equals(params.path(FRAME_ID).asText());
        if (document && mainFrame && !this.asked) {
            this.asked = true;
            proceed(id, headers(requested.path(HEADERS), request.headers()));
            return;
        }
        if (document && mainFrame) {
            // the page navigates: it is taken as it stands, and the navigation is not made
            navigationBlocked = true;
            if (committed) {
                result = rendered();
            }
            refuse(id);
            if (result == null) {
                throw new FetchFailedException("The page navigated before its document was rendered");
            }
            return;
        }
        String url = requested.path("url").asText("");
        if (document || requests + waiting.size() >= pageRequests || !reachable(url)) {
            // a frame's or a window's document, one too many, or where dc does not go
            refused++;
            refuse(id);
            return;
        }
        Waiting admitting = new Waiting(id, network(params, id), headers(requested.path(HEADERS), Map.of(USER_AGENT,
                List.of(context.userAgent()))));
        waiting.put(id, admitting);
        admitting.start(URI.create(url), requested.path("method").asText("GET"),
                Duration.ofNanos(Math.max(0, deadline - System.nanoTime())));
    }

    // the end of a request's wait for the limiter: let through, or failed when it was refused
    private void admitted(String id) throws IOException, InterruptedException {
        Waiting ended = waiting.remove(id);
        if (ended == null) {
            return;
        }
        AdmittedRequest admitted = ended.admitted();
        if (admitted == null) {
            refused++;
            refuse(id);
            return;
        }
        requests++;
        sent.put(ended.network, admitted);
        try {
            proceed(id, ended.admittedHeaders);
        } catch (Cdp.Refused _) {
            // the browser no longer holds it: it was not sent
            sent.remove(ended.network);
            admitted.close();
        }
    }

    // the answer to a request of the page, paused before the page reads it: told to the limiter of its host, then let
    // through, or failed when the limiter takes it for a block
    private void ownAnswered(String id, AdmittedRequest admitted, JsonNode params)
            throws IOException, InterruptedException {
        // however this ends (an interrupt while the body is read among them), the place is given back; a close after
        // answered() or failed() does nothing
        try {
            if (params.has(RESPONSE_ERROR_REASON)) {
                if (CONNECTION_FAILED.contains(params.path(RESPONSE_ERROR_REASON).asText())) {
                    admitted.failed();
                } else {
                    admitted.close();
                }
                refuse(id);
                return;
            }
            int answered = params.path(RESPONSE_STATUS_CODE).asInt();
            Map<String, List<String>> given = answerHeaders(params.path("responseHeaders"));
            byte[] read = null;
            if (admitted.readsBody()) {
                try {
                    read = body(id);
                } catch (FetchFailedException _) {
                    // a body the browser does not give, or one over the most, is not read: its cost adds nothing
                }
            }
            if (!admitted.answered(answered, given, read)) {
                refuse(id);
                return;
            }
            try {
                cdp.call("Fetch.continueResponse", Cdp.params().put(REQUEST_ID, id), session, deadline);
            } catch (Cdp.Refused _) {
                // the page went on without it
            }
        } finally {
            admitted.close();
        }
    }

    // a URL of the page's own origin, which dc reached for its document, or one dc's guard lets through
    private boolean reachable(String url) {
        URI uri;
        try {
            uri = new URI(url);
        } catch (URISyntaxException _) {
            return false;
        }
        return origin.equals(origin(uri)) || context.mayReach(uri);
    }

    // an answer, paused before the browser reads it: the document's, or one to a request of the page
    private void answered(JsonNode params) throws IOException, InterruptedException {
        String id = params.path(REQUEST_ID).asText();
        AdmittedRequest own = sent.remove(network(params, id));
        if (own != null) {
            ownAnswered(id, own, params);
            return;
        }
        if (!asked || committed || !frame.equals(params.path(FRAME_ID).asText())) {
            refuse(id);
            return;
        }
        if (params.has(RESPONSE_ERROR_REASON)) {
            throw new FetchFailedException("The browser could not load the page: "
                    + printable(params.path(RESPONSE_ERROR_REASON).asText(), NOT_A_NAME));
        }
        status = params.path(RESPONSE_STATUS_CODE).asInt();
        headers = answerHeaders(params.path("responseHeaders"));
        String type = first(headers, CONTENT_TYPE);
        if (REDIRECTS.contains(status) && first(headers, "location") != null) {
            // dc follows a redirect, one hop at a time, under its rules
            result = Fetched.bytes(request.url(), OptionalInt.of(status), headers, type, new byte[0], details(false));
            refuse(id);
            return;
        }
        if (status >= 200 && status < 300 && type != null && HTML.contains(mediaType(type))) {
            cdp.call("Fetch.continueResponse", Cdp.params().put(REQUEST_ID, id), session, deadline);
            committed = true;
            return;
        }
        byte[] body = body(id);
        result = Fetched.bytes(request.url(), OptionalInt.of(status), withoutTransfer(headers), type, body,
                details(false));
        refuse(id);
    }

    // the body of an answer that is not rendered, as the browser read it, within the most of a body
    private byte[] body(String id) throws IOException, InterruptedException {
        JsonNode read = cdp.call("Fetch.getResponseBody", Cdp.params().put(REQUEST_ID, id), session, deadline);
        String text = read.path("body").asText("");
        byte[] body;
        if (read.path("base64Encoded").asBoolean(false)) {
            try {
                body = Base64.getDecoder().decode(text);
            } catch (IllegalArgumentException _) {
                throw new FetchFailedException("The browser returned a body that is not base64");
            }
        } else {
            body = text.getBytes(StandardCharsets.UTF_8);
        }
        if (body.length > context.maxBodyBytes()) {
            throw new BodyTooLargeException("The body is larger than the maximum body size");
        }
        return body;
    }

    // the page as the browser has rendered it, with what the browser tells of it
    private Fetched rendered() throws IOException, InterruptedException {
        String html;
        try {
            html = cdp.call("LP.dump", Cdp.params().put("format", "html"), session, deadline).path("content")
                    .asText();
        } catch (Cdp.Refused _) {
            // a browser without Lightpanda's dump: the standard protocol's
            int root = cdp.call("DOM.getDocument", Cdp.params().put("depth", 0), session, deadline).path("root")
                    .path(NODE_ID).asInt();
            html = cdp.call("DOM.getOuterHTML", Cdp.params().put(NODE_ID, root), session, deadline)
                    .path("outerHTML").asText();
        }
        byte[] page = html.getBytes(StandardCharsets.UTF_8);
        if (page.length > context.maxBodyBytes()) {
            throw new BodyTooLargeException("The rendered page is larger than the maximum body size");
        }
        Map<String, String> details = details(true);
        try {
            JsonNode told = cdp.call("LP.getPageStatus", Cdp.params(), session, deadline);
            details.put("js-errors", String.valueOf(told.path("jsErrors").asInt(0)));
            if (told.path("botChallenge").asBoolean(false)) {
                details.put("bot-challenge", "true");
            }
        } catch (Cdp.Refused _) {
            // a browser that does not tell it
        }
        // the headers of the source's answer, but for what describes the body: the body is the browser's, UTF-8 HTML;
        // the validators (ETag, Last-Modified) are kept, as they describe the source's document, which a later crawl
        // asks about
        Map<String, List<String>> given = withoutTransfer(headers);
        given.put(CONTENT_TYPE, List.of(RENDERED_TYPE));
        return Fetched.bytes(request.url(), OptionalInt.of(status), given, RENDERED_TYPE, page,
                details);
    }

    // the selector of the fetch, looked for in the page until it matches, then the page is taken
    private void lookForTheSelector() throws IOException, InterruptedException {
        int root = cdp.call("DOM.getDocument", Cdp.params().put("depth", 0), session, deadline).path("root")
                .path(NODE_ID).asInt();
        int found;
        try {
            found = cdp.call("DOM.querySelector", Cdp.params().put(NODE_ID, root).put("selector", selector), session,
                    deadline).path(NODE_ID).asInt(0);
        } catch (Cdp.Refused _) {
            throw new FetchFailedException("The browser cannot parse the selector of the fetch");
        }
        if (found != 0) {
            result = rendered();
        } else {
            nextLook = System.nanoTime() + POLL;
        }
    }

    // what the fetch reports, which the manifest writes: whether it rendered, when, the page's requests, a navigation
    // it stopped, and the browser
    private Map<String, String> details(boolean rendered) {
        Map<String, String> details = new LinkedHashMap<>();
        details.put("rendered", String.valueOf(rendered));
        if (rendered) {
            details.put("wait", wait.written());
        }
        details.put("requests", String.valueOf(requests));
        details.put("requests-refused", String.valueOf(refused));
        if (navigationBlocked) {
            details.put("navigation", "blocked");
        }
        if (browser != null) {
            details.put("browser", browser);
        }
        return details;
    }

    // a paused request let through, with its headers
    private void proceed(String id, ArrayNode headers) throws IOException, InterruptedException {
        ObjectNode params = Cdp.params().put(REQUEST_ID, id);
        params.set(HEADERS, headers);
        cdp.call("Fetch.continueRequest", params, session, deadline);
    }

    // a paused request, or answer, not let through; the page sees a request the client blocked. The browser's answer
    // is waited for, so what the fetch reports is what the browser did before the fetch returns; one the browser no
    // longer holds (the page went on without it) has nothing left to fail
    private void refuse(String id) throws IOException, InterruptedException {
        try {
            cdp.call("Fetch.failRequest", Cdp.params().put(REQUEST_ID, id).put("errorReason", "BlockedByClient"),
                    session, deadline);
        } catch (Cdp.Refused _) {
            // the request is gone: it was not sent
        }
    }

    // a request of the page waiting for the limiter of its host on a virtual thread of its own, which puts its end
    // among the page's events; what it was admitted is taken once, by the page's thread, or given back by the waiting
    // thread itself when the fetch stopped it first
    private final class Waiting {

        private final String id;
        private final String network;
        // the headers the request is sent with once it is admitted
        private final ArrayNode admittedHeaders;
        private Thread thread;
        // under the lock of this object
        private AdmittedRequest admitted;
        private boolean stopped;

        Waiting(String id, String network, ArrayNode admittedHeaders) {
            this.id = id;
            this.network = network;
            this.admittedHeaders = admittedHeaders;
        }

        void start(URI url, String method, Duration within) {
            thread = Thread.ofVirtual().name("dc-browser-admission").start(() -> {
                AdmittedRequest given = null;
                try {
                    given = context.admit(request, url, method, within);
                } catch (InterruptedException _) {
                    // stopped: it took nothing, and nothing waits for it; the thread ends interrupted
                    Thread.currentThread().interrupt();
                    return;
                } catch (AdmissionRefusedException | RuntimeException _) {
                    // refused, or a limiter that failed, which lets nothing through: the request fails in the browser
                }
                synchronized (this) {
                    if (stopped) {
                        if (given != null) {
                            given.close();
                        }
                        return;
                    }
                    admitted = given;
                }
                cdp.wake(ADMITTED, Cdp.params().put(REQUEST_ID, id));
            });
        }

        synchronized AdmittedRequest admitted() {
            AdmittedRequest taken = admitted;
            admitted = null;
            return taken;
        }

        void stop() {
            synchronized (this) {
                stopped = true;
                if (admitted != null) {
                    admitted.close();
                    admitted = null;
                }
            }
            thread.interrupt();
        }
    }

    // what ties a request's answer to it: its id in the network, which a browser keeps from the request's pause to its
    // answer's (Lightpanda pauses the answer under an id of its own), or else the id of its pause (Chromium keeps it)
    private static String network(JsonNode params, String id) {
        String network = params.path("networkId").asText("");
        return network.isEmpty() ? id : network;
    }

    // the browser's headers of a request, each one the given set replaced, whatever the case of its name, and the
    // given ones after them
    private static ArrayNode headers(JsonNode browsers, Map<String, List<String>> given) {
        ArrayNode headers = Cdp.params().arrayNode();
        Set<String> replaced = new java.util.HashSet<>();
        given.keySet().forEach(name -> replaced.add(name.toLowerCase(Locale.ROOT)));
        browsers.properties().forEach(header -> {
            if (!replaced.contains(header.getKey().toLowerCase(Locale.ROOT))) {
                headers.addObject().put("name", header.getKey()).put(VALUE, header.getValue().asText());
            }
        });
        given.forEach((name, values) -> values.forEach(value -> headers.addObject().put("name", name)
                .put(VALUE, value)));
        return headers;
    }

    // the headers of an answer by name, in lower case, a name given twice with two values
    private static Map<String, List<String>> answerHeaders(JsonNode entries) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (JsonNode entry : entries) {
            String name = entry.path("name").asText("");
            if (!name.isEmpty()) {
                headers.computeIfAbsent(name.toLowerCase(Locale.ROOT), _ -> new ArrayList<>())
                        .add(entry.path(VALUE).asText(""));
            }
        }
        return headers;
    }

    private static Map<String, List<String>> withoutTransfer(Map<String, List<String>> headers) {
        Map<String, List<String>> kept = new LinkedHashMap<>(headers);
        kept.keySet().removeAll(OF_THE_TRANSFER);
        return kept;
    }

    private static String first(Map<String, List<String>> headers, String name) {
        List<String> values = headers.get(name);
        return values == null || values.isEmpty() ? null : values.getFirst();
    }

    private static String mediaType(String contentType) {
        int semicolon = contentType.indexOf(';');
        return (semicolon < 0 ? contentType : contentType.substring(0, semicolon)).strip().toLowerCase(Locale.ROOT);
    }

    // the origin of a URL, its scheme and host in lower case and the default port left out; empty for none
    static String origin(URI url) {
        String scheme = url.getScheme() == null ? "" : url.getScheme().toLowerCase(Locale.ROOT);
        String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
        if (host.isEmpty()) {
            return "";
        }
        int port = url.getPort();
        boolean byDefault = port < 0 || "http".equals(scheme) && port == 80 || "https".equals(scheme) && port == 443;
        return scheme + "://" + host + (byDefault ? "" : ":" + port);
    }

    // what the browser says, without what the pattern matches and at most 64 characters: an error's name or the
    // browser's, never a URL
    private static String printable(String text, String notKept) {
        String kept = text.replaceAll(notKept, "");
        return kept.length() > 64 ? kept.substring(0, 64) : kept;
    }
}
