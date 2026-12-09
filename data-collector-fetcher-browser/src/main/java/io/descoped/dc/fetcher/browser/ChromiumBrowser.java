package io.descoped.dc.fetcher.browser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.fetch.FetchFailedException;

import java.io.IOException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * A Chromium taken for one session: the endpoint's slot (one per endpoint), and the connection to the browser. It is
 * found through its DevTools server ({@code /json/version}), which names the browser's WebSocket, whose path changes
 * each time the browser starts; Chromium answers only a {@code Host} that is an address or {@code localhost}, so the
 * endpoint's host is resolved and its address connected to. A browser is used once: one that has a browser context
 * already (a session was in it, and its browser did not end) is closed, and its fresh one waited for, within the time
 * of the opening. Closing it ends the browser ({@code Browser.close}): its process exits, and the orchestrator starts a
 * fresh one (compose's {@code restart: always}, a Kubernetes Deployment); the slot is given back when the connection
 * has ended, or after a while.
 */
final class ChromiumBrowser {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long RETRY = TimeUnit.MILLISECONDS.toNanos(250);
    private static final Duration CLOSING = Duration.ofSeconds(10);
    private static final String BROWSER_PATH = "/devtools/browser/";

    private final SlotPool.Slot slot;
    private final Cdp cdp;
    private final URI webSocket;
    private boolean closed;

    private ChromiumBrowser(SlotPool.Slot slot, Cdp cdp, URI webSocket) {
        this.slot = slot;
        this.cdp = cdp;
        this.webSocket = webSocket;
    }

    /**
     * Takes a fresh browser of the pool, waiting for a free endpoint and for its browser to start, until the deadline.
     *
     * @param pool      the endpoints, a slot of one each
     * @param client    the client of the connection
     * @param deadline  the deadline, in {@link System#nanoTime()}
     * @param mostBytes the most bytes of a body
     * @param heard     given every message of the browser, for a test
     * @return the browser, to close
     * @throws IOException          when no endpoint is free, or none has a fresh browser, before the deadline
     * @throws InterruptedException when the thread is interrupted
     */
    static ChromiumBrowser take(SlotPool pool, HttpClient client, long deadline, long mostBytes,
                                Consumer<String> heard) throws IOException, InterruptedException {
        SlotPool.Slot slot = pool.take(deadline);
        try {
            IOException last = null;
            while (System.nanoTime() - deadline < 0) {
                try {
                    ChromiumBrowser browser = attempt(slot, client, deadline, mostBytes, heard);
                    if (browser != null) {
                        return browser;
                    }
                } catch (IOException e) {
                    // the browser is starting, after the one before it ended, or on its way out
                    last = e;
                    Thread.sleep(Duration.ofNanos(Math.clamp(deadline - System.nanoTime(), 0L, RETRY)));
                }
            }
            slot.failed();
            throw last instanceof FetchFailedException failed ? failed : new FetchFailedException("No fresh Chromium"
                    + " could be reached within the time of the opening");
        } catch (IOException | InterruptedException | RuntimeException e) {
            slot.close();
            throw e;
        }
    }

    // one attempt at the slot's browser: the browser when it is fresh, or null when it was used before and ends
    private static ChromiumBrowser attempt(SlotPool.Slot slot, HttpClient client, long deadline, long mostBytes,
                                           Consumer<String> heard) throws IOException, InterruptedException {
        URI webSocket = webSocket(client, slot.endpoint(), deadline);
        Cdp cdp = Cdp.connect(client, webSocket, deadline, mostBytes, ChromiumSession.EVENTS::contains, heard);
        ChromiumBrowser browser = new ChromiumBrowser(slot, cdp, webSocket);
        try {
            if (browser.fresh(deadline)) {
                return browser;
            }
        } catch (IOException e) {
            // a browser on its way out can take the connection and drop it before it answers
            cdp.close();
            throw e;
        }
        // used before: it ends, and the orchestrator starts a fresh one
        browser.end();
        return null;
    }

    // the browser's WebSocket, as its DevTools server names it, at the address of the endpoint
    private static URI webSocket(HttpClient client, URI endpoint, long deadline) throws IOException,
            InterruptedException {
        String address;
        try {
            InetAddress resolved = InetAddress.getByName(endpoint.getHost());
            address = resolved instanceof Inet6Address ? "[" + resolved.getHostAddress() + "]"
                    : resolved.getHostAddress();
        } catch (UnknownHostException _) {
            throw new FetchFailedException("The host of an endpoint of Chromium is not known");
        }
        String base = "http://" + address + ":" + endpoint.getPort();
        HttpResponse<String> answer;
        try {
            answer = client.send(HttpRequest.newBuilder(URI.create(base + "/json/version"))
                    .timeout(Duration.ofNanos(Math.max(1, deadline - System.nanoTime()))).GET().build(),
                    HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new FetchFailedException("Chromium could not be reached: " + e.getClass().getName());
        }
        if (answer.statusCode() != 200) {
            throw new FetchFailedException("Chromium's DevTools server answered " + answer.statusCode());
        }
        String path;
        try {
            path = URI.create(JSON.readTree(answer.body()).path("webSocketDebuggerUrl").asText("")).getRawPath();
        } catch (IOException | IllegalArgumentException _) {
            path = null;
        }
        if (path == null || !path.startsWith(BROWSER_PATH) || path.length() == BROWSER_PATH.length()) {
            throw new FetchFailedException("Chromium's DevTools server named no WebSocket of its browser");
        }
        return URI.create("ws://" + address + ":" + endpoint.getPort() + path);
    }

    // a browser no session has been in: it has no browser context of its own
    private boolean fresh(long deadline) throws IOException, InterruptedException {
        try {
            return command("Target.getBrowserContexts", Cdp.params(), null, deadline).path("browserContextIds")
                    .isEmpty();
        } catch (IOException | InterruptedException | RuntimeException e) {
            cdp.close();
            throw e;
        }
    }

    /**
     * The browser's WebSocket, at the address of its endpoint, which a second connection of the session's (the typing
     * connection) opens too.
     *
     * @return the {@code ws} URL
     */
    URI webSocket() {
        return webSocket;
    }

    /**
     * Sends a command of the session's ({@link ChromiumSession#COMMANDS}) and waits for its answer.
     *
     * @param method   the method, one of the session's
     * @param params   the parameters
     * @param session  the session of the page, or {@code null} for the browser
     * @param deadline the deadline, in {@link System#nanoTime()}
     * @return the result
     * @throws IOException           when the browser refuses it, does not answer in time, or the connection fails
     * @throws InterruptedException  when the thread is interrupted
     * @throws IllegalStateException when the method is not one of the session's
     */
    JsonNode command(String method, ObjectNode params, String session, long deadline) throws IOException,
            InterruptedException {
        if (!ChromiumSession.COMMANDS.contains(method)) {
            throw new IllegalStateException("A browser session does not send " + method);
        }
        return cdp.call(method, params, session, deadline);
    }

    /**
     * The next event of the browser the session keeps ({@link ChromiumSession#EVENTS}), waited for until the deadline.
     *
     * @param deadline the deadline, in {@link System#nanoTime()}
     * @return the event, or {@code null} when none came before the deadline
     * @throws IOException          when the connection failed or ended
     * @throws InterruptedException when the thread is interrupted
     */
    JsonNode event(long deadline) throws IOException, InterruptedException {
        return cdp.event(deadline);
    }

    // ends the browser and waits for its connection to end, so the endpoint is not taken again before it has gone
    private void end() throws InterruptedException {
        long deadline = System.nanoTime() + CLOSING.toNanos();
        try {
            cdp.send("Browser.close", Cdp.params(), null);
            cdp.awaitEnd(deadline);
        } finally {
            cdp.close();
        }
    }

    /**
     * Ends the browser, waits a while for it to go, and gives the endpoint back; once.
     */
    void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            end();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } finally {
            slot.close();
        }
    }
}
