package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.FetchFailedException;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.Session;
import io.descoped.dc.api.fetch.SessionRequest;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/**
 * The browser fetcher of one run: each attempt takes a slot of the pool of Lightpanda, connects to its browser, renders
 * the page ({@link PageFetch}), and gives the slot back, however it ended. An attempt ends a little before the time dc
 * gives it ({@link FetcherContext#timeout()}), so that it fails with its reason before dc interrupts it; an interrupt
 * ends it at once. Closing the connection drops the browser's page, its requests and its cookies. It is closed with the
 * WebSocket's handshake ({@link Cdp#end(long)}), and the slot given back once the browser has answered the close, or a
 * second after when it does not: Lightpanda frees its place of the connection only as its page ends, so a slot given
 * back sooner can find the browser still full. A journey's session is opened in a Chromium of its own
 * ({@link ChromiumSession}), with {@code engine = 'chromium'}.
 */
final class BrowserFetcher implements Fetcher {

    // the most an attempt ends before dc's timeout, so that it says why
    private static final Duration MARGIN = Duration.ofSeconds(1);
    // the most the browser's answer to the connection's close is waited for, before the connection is aborted
    private static final Duration CLOSING = Duration.ofSeconds(1);

    private final SlotPool pool;
    private final SlotPool chromium;
    private final BrowserSettings settings;
    private final FetcherContext context;
    private final HttpClient client;

    BrowserFetcher(SlotPool pool, SlotPool chromium, BrowserSettings settings, FetcherContext context) {
        this.pool = pool;
        this.chromium = chromium;
        this.settings = settings;
        this.context = context;
        this.client = HttpClient.newBuilder().build();
    }

    @Override
    public Fetched fetch(FetchRequest request) throws IOException, InterruptedException {
        long timeout = context.timeout().toNanos();
        long deadline = System.nanoTime() + timeout - Math.min(timeout / 10, MARGIN.toNanos());
        if (engine(request.options()) != Engine.LIGHTPANDA) {
            throw new FetchFailedException("The engine chromium opens the browser session of a journey; a page is"
                    + " rendered by lightpanda");
        }
        if (pool == null) {
            throw new FetchFailedException(BrowserSettings.ENDPOINTS + " names no Lightpanda to render a page in");
        }
        if (!"GET".equals(request.method())) {
            throw new FetchFailedException("The browser renders a GET only; a " + request.method() + " is sent through http");
        }
        Object written = request.options().get(BrowserFetcherProvider.WAIT);
        Wait wait = Wait.of(written instanceof String text ? text : null);
        if (wait == null) {
            throw new FetchFailedException("The option wait is " + Wait.names() + ", one of them");
        }
        String selector = request.options().get(BrowserFetcherProvider.SELECTOR) instanceof String text ? text : null;
        if (selector != null && !BrowserFetcherProvider.selector(selector)) {
            throw new FetchFailedException("The option selector is not a selector the browser is given");
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("The attempt was stopped before it started");
        }
        try (SlotPool.Slot slot = pool.take(deadline)) {
            Cdp cdp;
            try {
                cdp = Cdp.connect(client, slot.endpoint(), deadline, context.maxBodyBytes());
            } catch (IOException e) {
                slot.failed();
                throw e;
            }
            try {
                return new PageFetch(cdp, request, context, settings.pageRequests(), wait, selector, deadline).run();
            } finally {
                // the slot is given back once the browser has let go of the connection, or a while after
                cdp.end(System.nanoTime() + CLOSING.toNanos());
            }
        }
    }

    @Override
    public Session session(SessionRequest request) throws IOException, InterruptedException {
        if (engine(request.options()) != Engine.CHROMIUM) {
            throw new FetchFailedException("A browser session is opened with engine = 'chromium'; Lightpanda renders"
                    + " pages only");
        }
        if (request.options().get(BrowserFetcherProvider.WAIT) != null
                || request.options().get(BrowserFetcherProvider.SELECTOR) != null) {
            throw new FetchFailedException("The options wait and selector are a page's; a session waits with the"
                    + " journey's steps");
        }
        if (chromium == null) {
            throw new FetchFailedException(BrowserSettings.CHROMIUM_ENDPOINTS + " names no Chromium to open a session"
                    + " in");
        }
        if (Thread.currentThread().isInterrupted()) {
            throw new InterruptedException("The session was stopped before it opened");
        }
        // what the browser says is heard only by a test: in a run the consumer does nothing, and nothing keeps it
        return ChromiumSession.open(chromium, settings.egress(), client, request, context, _ -> {
        });
    }

    // the engine the options name; one that is none fails the attempt
    private static Engine engine(Map<String, Object> options) throws FetchFailedException {
        Object written = options.get(BrowserFetcherProvider.ENGINE);
        Engine engine = Engine.of(written instanceof String text ? text : null);
        if (engine == null) {
            throw new FetchFailedException("The option engine is " + Engine.names() + ", one of them");
        }
        return engine;
    }

    @Override
    public void close() {
        client.shutdownNow();
    }
}
