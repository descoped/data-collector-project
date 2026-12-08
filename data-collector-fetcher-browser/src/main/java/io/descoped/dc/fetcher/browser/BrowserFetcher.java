package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.FetchFailedException;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;

/**
 * The browser fetcher of one run: each attempt takes a slot of the pool, connects to its browser, renders the page
 * ({@link PageFetch}), and gives the slot back, however it ended. An attempt ends a little before the time dc gives it
 * ({@link FetcherContext#timeout()}), so that it fails with its reason before dc interrupts it; an interrupt ends it at
 * once. Closing the connection drops the browser's page, its requests and its cookies.
 */
final class BrowserFetcher implements Fetcher {

    // the most an attempt ends before dc's timeout, so that it says why
    private static final Duration MARGIN = Duration.ofSeconds(1);

    private final SlotPool pool;
    private final BrowserSettings settings;
    private final FetcherContext context;
    private final HttpClient client;

    BrowserFetcher(SlotPool pool, BrowserSettings settings, FetcherContext context) {
        this.pool = pool;
        this.settings = settings;
        this.context = context;
        this.client = HttpClient.newBuilder().build();
    }

    @Override
    public Fetched fetch(FetchRequest request) throws IOException, InterruptedException {
        long timeout = context.timeout().toNanos();
        long deadline = System.nanoTime() + timeout - Math.min(timeout / 10, MARGIN.toNanos());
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
            try (cdp) {
                return new PageFetch(cdp, request, context, settings.pageRequests(), wait, selector, deadline).run();
            }
        }
    }

    @Override
    public void close() {
        client.shutdownNow();
    }
}
