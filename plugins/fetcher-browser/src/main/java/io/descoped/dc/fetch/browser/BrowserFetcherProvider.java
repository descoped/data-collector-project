package io.descoped.dc.fetch.browser;

import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.model.FeatureVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The fetcher {@code browser} ({@code browser 1}): a page rendered by a headless browser, Lightpanda, which runs
 * unchanged in containers of its own and is reached over the Chrome DevTools Protocol; and the browser session of a
 * journey, in a Chromium of its own ({@code engine = 'chromium'}, {@code ChromiumSession}). A text names it for the
 * HTML pages of a crawl, or for a request:
 * <pre>
 * uses api 1, crawl 1, browser 1
 * crawl site "/" {
 *   fetch with browser(wait = 'networkidle', selector = 'main a')
 *   ...
 * }
 * </pre>
 * Each page is rendered in a fresh browser of a slot of the pool ({@link BrowserSettings}): the document's request
 * gets the request's headers, and what the page asks for besides it is held to dc's rules ({@link PageFetch}). The
 * rendered HTML is the document; a redirect, an answer that is not HTML, and one that is not a success are given as
 * the source gave them, unrendered. The options:
 * <ul>
 *     <li>{@code wait}: the moment the page is taken, {@code load}, {@code domcontentloaded} or {@code networkidle}
 *     (the default: no request of the page has been open for half a second);</li>
 *     <li>{@code selector}: a CSS selector the page must match before it is taken, waited for after {@code wait}.</li>
 *     <li>{@code engine}: {@code lightpanda}, the default, which renders pages, or {@code chromium}, which opens the
 *     browser session of a journey ({@code fetch with browser(engine = 'chromium')}), and renders no page.</li>
 * </ul>
 * Both wait within the time of the attempt ({@code data.collector.http.request-timeout}); a page that does not
 * get there in time fails the attempt, and its slot is given back. The pools of slots are the provider's, shared by
 * every run of the process that names the same endpoints.
 */
public final class BrowserFetcherProvider implements FetcherProvider {

    /**
     * The name of the fetcher.
     */
    public static final String NAME = "browser";

    /**
     * The option of the moment the page is taken.
     */
    public static final String WAIT = "wait";

    /**
     * The option of the CSS selector the page must match.
     */
    public static final String SELECTOR = "selector";

    /**
     * The option that names the browser's engine: {@code lightpanda} (the default) or {@code chromium}.
     */
    public static final String ENGINE = "engine";

    private static final Logger LOG = LoggerFactory.getLogger(BrowserFetcherProvider.class);
    private static final int MOST_SELECTOR = 1024;

    // a pool for each set of endpoints and slots the runs of the process name, kept for the process's life and never
    // dropped: they are as many as the configurations of the browser that the process is given, a handful, and a pool
    // holds no connection between pages, only its counts
    private final Map<String, SlotPool> pools = new ConcurrentHashMap<>();

    /**
     * Creates the provider, as the service loader does; it holds no slot until a run opens a fetcher.
     */
    public BrowserFetcherProvider() {
        // the pools are made when a run names their endpoints
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public FeatureVersion version() {
        return FeatureVersion.of(1);
    }

    @Override
    public String meaning() {
        return "Renders a page in a headless browser (Lightpanda, over the Chrome DevTools Protocol) and returns the "
                + "rendered HTML, applying dc's address guard to every request the page makes. A redirect, and a "
                + "response that is not HTML or not successful, is returned as the source sent it. With engine = "
                + "'chromium', it opens a journey's browser session in a dedicated Chromium that is used once.";
    }

    @Override
    public List<FetcherOption> options() {
        return List.of(
                new FetcherOption(WAIT, ArgumentType.TEXT, "When the page is captured: load, domcontentloaded or "
                        + "networkidle (the default: no request of the page has been open for half a second).",
                        false),
                new FetcherOption(SELECTOR, ArgumentType.TEXT, "A CSS selector the page must match before it is "
                        + "captured; the fetcher waits for it after wait, within the attempt's timeout.", false),
                new FetcherOption(ENGINE, ArgumentType.TEXT, "The browser: lightpanda (the default), which renders "
                        + "pages, or chromium, which opens a journey's browser session.", false));
    }

    @Override
    public List<String> check(Map<String, Object> options) {
        List<String> problems = new ArrayList<>();
        if (options.get(WAIT) instanceof String wait && Wait.of(wait) == null) {
            problems.add("the option wait is " + Wait.names() + ", one of them");
        }
        if (options.get(SELECTOR) instanceof String selector && !selector(selector)) {
            problems.add("the option selector is a CSS selector of at most " + MOST_SELECTOR + " characters, not"
                    + " blank and without a control character");
        }
        if (options.get(ENGINE) instanceof String engine && Engine.of(engine) == null) {
            problems.add("the option engine is " + Engine.names() + ", one of them");
        }
        return problems;
    }

    // a selector the browser is given: not blank, not too long, and no control character
    static boolean selector(String selector) {
        return !selector.isBlank() && selector.length() <= MOST_SELECTOR
                && selector.chars().noneMatch(Character::isISOControl);
    }

    @Override
    public boolean sessions() {
        return true;
    }

    @Override
    public Fetcher open(FetcherContext context) {
        BrowserSettings settings;
        try {
            settings = BrowserSettings.of(context);
        } catch (IllegalArgumentException e) {
            // dc shows the class of a provider's failure only: the reason, which names a key and never a value, is
            // logged
            LOG.error("The fetcher browser cannot be opened: {}", e.getMessage());
            throw e;
        }
        SlotPool pool = settings.endpoints().isEmpty() ? null : pools.computeIfAbsent(
                settings.endpoints() + " " + settings.slotsPerEndpoint(),
                _ -> new SlotPool(settings.endpoints(), settings.slotsPerEndpoint()));
        // a Chromium opens one session at a time
        SlotPool chromium = settings.chromium().isEmpty() ? null : pools.computeIfAbsent(
                "chromium " + settings.chromium(), _ -> new SlotPool(settings.chromium(), 1));
        return new BrowserFetcher(pool, chromium, settings, context);
    }
}
