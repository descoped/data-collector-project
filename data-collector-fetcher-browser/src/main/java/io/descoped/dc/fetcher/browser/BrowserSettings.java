package io.descoped.dc.fetcher.browser;

import io.descoped.dc.api.fetch.FetcherContext;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What the operator sets for the browser fetcher: the endpoints of the Lightpanda browsers, each a {@code ws} or
 * {@code wss} URL of a Chrome DevTools Protocol server ({@value #ENDPOINTS}, separated by commas or spaces), the slots
 * of each, the pages it renders at once ({@value #SLOTS}, 5; a Lightpanda started with {@code --cdp-max-connections} of
 * the same number), the most requests a page may make besides its document ({@value #PAGE_REQUESTS}, 100; 0 lets a
 * page make none), and the endpoints of the Chromium browsers that open the sessions of journeys, each the
 * {@code http} URL of its DevTools server ({@value #CHROMIUM_ENDPOINTS}), one session at a time each, with the egress
 * proxy their sessions go out through ({@value #CHROMIUM_EGRESS}, the {@code http} URL of the proxy as the browser
 * reaches it; without it no session opens). At least one of the two lists of endpoints is set. A refusal names the
 * key, never the value.
 *
 * @param endpoints        the endpoints of Lightpanda, in the order written; empty when none is set
 * @param slotsPerEndpoint the slots of each, 1 or more
 * @param pageRequests     the most requests of a page besides its document, 0 or more
 * @param chromium         the endpoints of Chromium, in the order written; empty when none is set
 * @param egress           the egress proxy of a session, or {@code null} when none is set
 */
record BrowserSettings(List<URI> endpoints, int slotsPerEndpoint, int pageRequests, List<URI> chromium, URI egress) {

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
    /**
     * The key of the endpoints of Chromium.
     */
    static final String CHROMIUM_ENDPOINTS = "data.collector.browser.chromium.endpoints";
    /**
     * The key of the egress proxy of a session.
     */
    static final String CHROMIUM_EGRESS = "data.collector.browser.chromium.egress-proxy";

    private static final int DEFAULT_SLOTS = 5;
    private static final int DEFAULT_PAGE_REQUESTS = 100;

    BrowserSettings {
        endpoints = List.copyOf(endpoints);
        chromium = List.copyOf(chromium);
    }

    /**
     * The settings a run's configuration gives.
     *
     * @param context the context of the run
     * @return the settings
     * @throws IllegalArgumentException when no endpoint is set, an endpoint of Lightpanda is not a {@code ws} or
     *                                  {@code wss} URL with a host, one of Chromium not an {@code http} URL with a
     *                                  host and a port, or a number is not one of its range; the message names the key
     */
    static BrowserSettings of(FetcherContext context) {
        List<URI> endpoints = list(context, ENDPOINTS).stream().map(BrowserSettings::endpoint).toList();
        List<URI> chromium = list(context, CHROMIUM_ENDPOINTS).stream().map(BrowserSettings::chromium).toList();
        if (endpoints.isEmpty() && chromium.isEmpty()) {
            throw new IllegalArgumentException(ENDPOINTS + " names no endpoint of a browser (the ws:// URL of each"
                    + " Lightpanda), nor does " + CHROMIUM_ENDPOINTS + " (the http:// URL of each Chromium)");
        }
        List<String> egress = list(context, CHROMIUM_EGRESS);
        if (egress.size() > 1) {
            throw new IllegalArgumentException(CHROMIUM_EGRESS + " names more than one proxy");
        }
        return new BrowserSettings(endpoints, number(context, SLOTS, DEFAULT_SLOTS, 1),
                number(context, PAGE_REQUESTS, DEFAULT_PAGE_REQUESTS, 0), chromium,
                egress.isEmpty() ? null : http(egress.getFirst(), CHROMIUM_EGRESS));
    }

    private static List<String> list(FetcherContext context, String key) {
        String written = context.configuration(key).orElse("").strip();
        List<String> parts = new ArrayList<>();
        for (String part : written.split("[,\\s]+")) {
            if (!part.isEmpty()) {
                parts.add(part);
            }
        }
        return parts;
    }

    // the DevTools server of a Chromium: an http URL with a host and a port, which names no path; the session asks it
    // for the browser's WebSocket, whose path changes each time the browser starts
    private static URI chromium(String text) {
        return http(text, CHROMIUM_ENDPOINTS);
    }

    // an http URL with a host and a port, and nothing else
    private static URI http(String text, String key) {
        URI uri;
        try {
            uri = new URI(text);
        } catch (URISyntaxException _) {
            throw new IllegalArgumentException("An endpoint of " + key + " is not a URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        if (!scheme.equals("http") || uri.getHost() == null || uri.getPort() < 0 || uri.getRawUserInfo() != null
                || !(path.isEmpty() || path.equals("/")) || uri.getRawQuery() != null) {
            throw new IllegalArgumentException("An endpoint of " + key + " is not an http URL with a host and a port,"
                    + " and nothing else");
        }
        return uri;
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
