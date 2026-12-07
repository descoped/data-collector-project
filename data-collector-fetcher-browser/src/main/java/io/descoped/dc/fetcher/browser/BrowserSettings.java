package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.FetcherContext;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What the operator sets for the browser fetcher: the endpoints of the browsers, each a {@code ws} or {@code wss} URL
 * of a Chrome DevTools Protocol server ({@value #ENDPOINTS}, separated by commas or spaces; required), the slots of
 * each, the pages it renders at once ({@value #SLOTS}, 5; a Lightpanda started with
 * {@code --cdp-max-connections} of the same number), and the most requests a page may make besides its document
 * ({@value #PAGE_REQUESTS}, 100; 0 lets a page make none). A refusal names the key, never the value.
 *
 * @param endpoints        the endpoints, in the order written
 * @param slotsPerEndpoint the slots of each, 1 or more
 * @param pageRequests     the most requests of a page besides its document, 0 or more
 */
record BrowserSettings(List<URI> endpoints, int slotsPerEndpoint, int pageRequests) {

    /**
     * The key of the endpoints.
     */
    static final String ENDPOINTS = "data.collector.browser.endpoints";
    /**
     * The key of the slots of each endpoint.
     */
    static final String SLOTS = "data.collector.browser.slots-per-endpoint";
    /**
     * The key of the most requests of a page besides its document.
     */
    static final String PAGE_REQUESTS = "data.collector.browser.page-requests";

    private static final int DEFAULT_SLOTS = 5;
    private static final int DEFAULT_PAGE_REQUESTS = 100;

    BrowserSettings {
        endpoints = List.copyOf(endpoints);
    }

    /**
     * The settings a run's configuration gives.
     *
     * @param context the context of the run
     * @return the settings
     * @throws IllegalArgumentException when no endpoint is set, an endpoint is not a {@code ws} or {@code wss} URL
     *                                  with a host, or a number is not one of its range; the message names the key
     */
    static BrowserSettings of(FetcherContext context) {
        String written = context.configuration(ENDPOINTS).orElse("").strip();
        List<URI> endpoints = new ArrayList<>();
        for (String part : written.split("[,\\s]+")) {
            if (!part.isEmpty()) {
                endpoints.add(endpoint(part));
            }
        }
        if (endpoints.isEmpty()) {
            throw new IllegalArgumentException(ENDPOINTS + " names no endpoint of a browser: the ws:// URL of each");
        }
        return new BrowserSettings(endpoints, number(context, SLOTS, DEFAULT_SLOTS, 1),
                number(context, PAGE_REQUESTS, DEFAULT_PAGE_REQUESTS, 0));
    }

    private static URI endpoint(String text) {
        URI uri;
        try {
            uri = new URI(text);
        } catch (URISyntaxException _) {
            throw new IllegalArgumentException("An endpoint of " + ENDPOINTS + " is not a URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("ws") && !scheme.equals("wss") || uri.getHost() == null || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("An endpoint of " + ENDPOINTS + " is not a ws or wss URL with a host"
                    + " and no user information");
        }
        return uri;
    }

    private static int number(FetcherContext context, String key, int byDefault, int least) {
        String written = context.configuration(key).orElse("").strip();
        if (written.isEmpty()) {
            return byDefault;
        }
        int value;
        try {
            value = Integer.parseInt(written);
        } catch (NumberFormatException _) {
            throw new IllegalArgumentException(key + " is not a whole number");
        }
        if (value < least) {
            throw new IllegalArgumentException(key + " is below " + least);
        }
        return value;
    }
}
