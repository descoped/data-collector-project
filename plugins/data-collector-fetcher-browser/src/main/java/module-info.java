/**
 * The fetcher {@code browser}: pages rendered by a headless browser, Lightpanda, and the browser session of a journey in
 * Chromium, each running unchanged in containers of its own and reached over the Chrome DevTools Protocol with the JDK's
 * WebSocket. A plug-in on the fetcher
 * interface of {@code io.descoped.dc.api.fetch} alone; a text names it with {@code fetch with browser(...)} and
 * {@code uses browser 1}. The module exports nothing: dc finds the fetcher by its name among the providers of
 * {@link io.descoped.dc.api.fetch.FetcherProvider}.
 */
module io.descoped.dc.fetcher.browser {

    requires io.descoped.dc.api;
    requires com.fasterxml.jackson.databind;
    requires java.net.http;
    requires org.slf4j;

    provides io.descoped.dc.api.fetch.FetcherProvider with io.descoped.dc.fetcher.browser.BrowserFetcherProvider;
}
