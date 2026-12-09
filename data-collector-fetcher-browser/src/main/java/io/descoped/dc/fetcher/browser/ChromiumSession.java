package io.descoped.dc.fetcher.browser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchFailedException;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.SecretInput;
import io.descoped.dc.api.fetch.Session;
import io.descoped.dc.api.fetch.SessionRedirect;
import io.descoped.dc.api.fetch.SessionRequest;
import io.descoped.dc.api.fetch.SessionWait;

import java.io.IOException;
import java.net.HttpCookie;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * The browser session of a journey in a Chromium of its own: the session takes the browser's endpoint for itself (a
 * slot of one), opens a browser context and a page in it, runs the journey's steps on the page one at a time, and at
 * the end closes the browser ({@code Browser.close}), whose process ends; the operator's orchestrator starts a fresh one
 * ({@link ChromiumBrowser}). The rule of the protocol that holds whatever the steps type:
 * <ul>
 *     <li><b>Commands only.</b> The session enables no domain of the protocol, so the browser reports nothing of its
 *     own accord: not its traffic ({@code Network}, {@code Fetch}: a paused request carries a form's body and its
 *     headers), not the page's output ({@code Runtime}, {@code Log}, {@code Console}: what a script logs or throws),
 *     not the page's document ({@code DOM}: a node's attributes and text as a script changes them), not the page's
 *     events ({@code Page}: a dialog's message, a URL with what a script put in it), and not the targets
 *     ({@code Target.setDiscoverTargets}: a page's title and URL). It sends only the commands of {@link #COMMANDS};
 *     what the browser sends unasked is dropped as it comes. The one exception is the redirect of a login of the
 *     authorization code grant ({@link SessionRequest#redirect()}): the session enables {@code Fetch} for one pattern
 *     alone, a navigation of the page to the redirect URI whose query holds the state of the login's request
 *     ({@link SessionRedirect#pattern()}). The login pushed its request to the issuer, so the state is never in the
 *     browser before the issuer sends it there, and no script of a page can make a request the pattern matches; a
 *     request it does not match is never paused or reported. Only {@code Fetch.requestPaused} is kept, and of it only
 *     the URL and the request's id are read; the request is failed ({@code Fetch.failRequest}), so the code in it
 *     never leaves the browser, and the session then gives no page and no cookies.</li>
 *     <li><b>Answers of yes or no.</b> A step runs a function of the plug-in's own in a world of its own beside the
 *     page's scripts ({@code Page.createIsolatedWorld}), which a script of the page cannot change, with the selector
 *     or the text as an argument, never spliced into code; it gives back a code, coordinates or a yes or no, never
 *     what the page holds.</li>
 *     <li><b>A secret typed over a connection of its own.</b> A {@code type} opens a second connection, to the page's
 *     own WebSocket ({@link TypingConnection}), whose one message carrying the secret is built in guarded memory and
 *     written from there: the JDK's WebSocket would copy it into the heap. With the connection open, it focuses its
 *     field with a function of the plug-in's, which gives back the origin of the top document and the time the
 *     document began ({@code performance.timeOrigin}); the secret may go to that origin ({@link SecretInput#mayGoTo}),
 *     or nothing is typed. Only a field of the top document is typed into: the function finds its field with the top
 *     document's {@code querySelector}, which does not look into a frame. The secret is then typed by
 *     {@code Input.insertText}, the one message between the check and the typing, and a second function checks that
 *     the document, its origin and the focused element are still the ones checked; when one is not, the step fails,
 *     and neither that document nor the one checked is read. The browser types into what has the focus when the
 *     message comes, so a page that moves the focus or leaves its document in that moment has the secret before the
 *     check after finds out: the check makes the run fail, it cannot take the secret back.</li>
 *     <li><b>The page after the document changed.</b> Once a step has typed into a document, the page and the cookies
 *     are read only when the top document is another one: a script of the page may copy what was typed into the page,
 *     so a wait that matched on it does not make it safe to read. The page's function itself gives nothing of a
 *     document typed into, so the check and the reading are one call.</li>
 * </ul>
 * What a session reaches is held two ways. Its browser context goes out through the operator's egress proxy
 * ({@code data.collector.browser.chromium.egress-proxy}), which allows the hosts the operator lists and refuses
 * loopback, private, link-local, shared and metadata addresses; without one no session opens. And each URL the session
 * opens itself (its first, and each {@link #go}) is one dc's guard lets through ({@link FetcherContext#mayReach}), asked
 * before the browser is. The redirects the browser follows and what a page loads are the browser's, held by the proxy:
 * to stop them one by one the session would have to have the browser report its traffic, which carries what was typed.
 * A click is a press and a release of the mouse at the middle of the element, as a person clicks; a choice sets the
 * option and tells the page with {@code input} and {@code change} events. Each step but a wait ends within the time dc gives an attempt
 * ({@link FetcherContext#timeout()}), a wait within its own bound. A step that fails, or is interrupted, stops the
 * session: what follows fails until it is closed. Nothing of the session is logged, nor is a URL, a selector, a value
 * or a page's content put in a message.
 */
final class ChromiumSession implements Session {

    /**
     * The commands the session sends, and no other: none enables a domain, or asks the browser to report anything a page
     * does. {@code Browser.close} ends the browser at the end.
     */
    static final Set<String> COMMANDS = Set.of(
            "Browser.getVersion", "Browser.setDownloadBehavior", "Browser.close",
            "Target.getBrowserContexts", "Target.createBrowserContext", "Target.createTarget", "Target.attachToTarget",
            "Emulation.setUserAgentOverride",
            "Page.navigate", "Page.createIsolatedWorld",
            "Runtime.callFunctionOn",
            "Input.dispatchMouseEvent",
            // on the typing connection alone, to the page's WebSocket: the one message that carries a secret
            "Input.insertText",
            "Storage.getCookies",
            // of a session that catches a login's redirect alone: one pattern, and the paused navigation failed
            "Fetch.enable", "Fetch.failRequest");

    /**
     * The events of the browser the session keeps, and no other: the navigation to a login's redirect, which the one
     * pattern of {@code Fetch.enable} pauses.
     */
    static final Set<String> EVENTS = Set.of("Fetch.requestPaused");

    private static final String TYPE = "text/html; charset=utf-8";
    private static final String WORLD = "data-collector";
    private static final long POLL = TimeUnit.MILLISECONDS.toNanos(100);
    // what is left out of an error the browser names: all but letters, digits, '_', ':', '.' and '-'
    private static final String NOT_A_NAME = "[^A-Za-z0-9_:.-]";
    private static final String BROWSER_CONTEXT_ID = "browserContextId";
    private static final String VALUE = "value";

    // the functions of the steps, each run in the session's own world with its arguments as values
    private static final String STATE = """
            function () {
              const entry = performance.getEntriesByType('navigation')[0];
              return [document.readyState, entry ? entry.responseStatus || 0 : 0,
                location.protocol === 'chrome-error:', performance.timeOrigin];
            }""";
    private static final String AT_URL = "function (prefix) { return location.href.startsWith(prefix); }";
    private static final String HAS_TEXT =
            "function (text) { return document.body !== null && document.body.textContent.includes(text); }";
    private static final String HAS_ELEMENT = """
            function (selector) {
              try { return document.querySelector(selector) !== null; } catch (e) { return 'selector'; }
            }""";
    private static final String CLICK_AT = """
            function (selector) {
              let element;
              try { element = document.querySelector(selector); } catch (e) { return 'selector'; }
              if (element === null) return 'none';
              element.scrollIntoView({block: 'center', inline: 'center'});
              const box = element.getBoundingClientRect();
              if (box.width === 0 || box.height === 0) return 'hidden';
              const x = box.left + box.width / 2;
              const y = box.top + box.height / 2;
              const at = document.elementFromPoint(x, y);
              if (at === null || (at !== element && !element.contains(at))) return 'covered';
              return [x, y];
            }""";
    private static final String CHOOSE = """
            function (selector, value) {
              let element;
              try { element = document.querySelector(selector); } catch (e) { return 'selector'; }
              if (element === null) return 'none';
              if (!(element instanceof HTMLSelectElement)) return 'not-select';
              const index = Array.from(element.options).findIndex(option => option.value === value);
              if (index < 0) return 'no-option';
              element.selectedIndex = index;
              element.dispatchEvent(new Event('input', {bubbles: true}));
              element.dispatchEvent(new Event('change', {bubbles: true}));
              return 'ok';
            }""";
    // the field of a type, in the top document, chosen and focused and kept in the session's world: the origin of the
    // document and the time it began; what the field held is selected, so what is typed replaces it
    private static final String FOCUS = """
            function (selector) {
              let element;
              try { element = document.querySelector(selector); } catch (e) { return 'selector'; }
              if (element === null) return 'none';
              const text = element instanceof HTMLInputElement || element instanceof HTMLTextAreaElement;
              if (!text && !element.isContentEditable) return 'not-field';
              if (element.disabled || element.readOnly) return 'not-editable';
              element.scrollIntoView({block: 'center', inline: 'center'});
              element.focus();
              if (document.activeElement !== element) return 'not-focused';
              if (text && typeof element.select === 'function') element.select();
              globalThis.typedField = element;
              return [location.origin, performance.timeOrigin];
            }""";
    // after a type: the origin of the document, the time it began, and whether the field focused is still the focused
    // element; in another document, the session's world is a new one, which holds no field
    private static final String TYPED = """
            function () {
              const field = globalThis.typedField;
              globalThis.typedField = undefined;
              return [location.origin, performance.timeOrigin,
                field !== undefined && field.isConnected && document.activeElement === field];
            }""";
    // whether the document is one a step typed into: the times the documents typed into began are the arguments
    private static final String TYPED_INTO = """
            function (...typed) {
              return typed.some(began => Math.abs(performance.timeOrigin - began) < 0.001);
            }""";
    private static final String PAGE = """
            function (...typed) {
              if (typed.some(began => Math.abs(performance.timeOrigin - began) < 0.001)) return 'typed';
              const type = document.doctype;
              const root = document.documentElement;
              return [location.href, (type ? new XMLSerializer().serializeToString(type) : '')
                + (root ? root.outerHTML : '')];
            }""";

    private final ChromiumBrowser browser;
    private final FetcherContext context;
    private final String browserContext;
    private final String target;
    private final String session;
    private final String product;
    private final Consumer<String> heard;
    private URI opened;
    private int world;
    // the redirect of a login the session catches, or null; and the one it caught, until it is handed over: it holds
    // the code
    private final SessionRedirect redirect;
    private volatile URI caught;
    // the times the documents a step typed into began: the page and the cookies of these are not read
    private final List<Double> typedInto = new ArrayList<>();
    private volatile boolean stopped;
    private volatile boolean closed;

    private ChromiumSession(ChromiumBrowser browser, FetcherContext context, String browserContext, String target,
                            String session, String product, Consumer<String> heard, SessionRedirect redirect) {
        this.redirect = redirect;
        this.browser = browser;
        this.context = context;
        this.browserContext = browserContext;
        this.target = target;
        this.session = session;
        this.product = product;
        this.heard = heard;
    }

    /**
     * Opens a session at its URL: takes a browser of the pool for the session alone, opens a browser context and a page,
     * and goes to the URL.
     *
     * @param pool    the endpoints of Chromium, one session each
     * @param egress  the egress proxy of the session, as the browser reaches it; {@code null} when the operator set
     *                none, and no session opens
     * @param client  the client of the connection
     * @param request the URL and the options
     * @param context the context of the run
     * @param heard   given every message of the browser, for a test; nothing else keeps it
     * @return the session, at the page of its URL
     * @throws IOException          when no proxy is set, dc's guard refuses the URL, no browser is free or fresh in
     *                              time, or the page cannot be opened
     * @throws InterruptedException when the thread is interrupted
     */
    static ChromiumSession open(SlotPool pool, URI egress, HttpClient client, SessionRequest request,
                                FetcherContext context, Consumer<String> heard) throws IOException,
            InterruptedException {
        if (egress == null) {
            throw new FetchFailedException("No browser session opens without an egress proxy: "
                    + BrowserSettings.CHROMIUM_EGRESS + " names none");
        }
        guard(context, request.url());
        long deadline = System.nanoTime() + context.timeout().toNanos();
        ChromiumBrowser browser = ChromiumBrowser.take(pool, client, deadline, context.maxBodyBytes(), heard);
        ChromiumSession opened = null;
        try {
            JsonNode version = browser.command("Browser.getVersion", Cdp.params(), null, deadline);
            String product = printable(version.path("product").asText(""), "[^A-Za-z0-9_./ -]");
            String userAgent = version.path("userAgent").asText("");
            // every request of the context goes through the proxy, the loopback address's too
            String browserContext = browser.command("Target.createBrowserContext", Cdp.params()
                    .put("disposeOnDetach", true).put("proxyServer", "http://" + egress.getRawAuthority())
                    .put("proxyBypassList", "<-loopback>"), null, deadline).path(BROWSER_CONTEXT_ID).asText();
            // a click that downloads a file saves nothing
            browser.command("Browser.setDownloadBehavior", Cdp.params().put("behavior", "deny")
                    .put(BROWSER_CONTEXT_ID, browserContext), null, deadline);
            String target = browser.command("Target.createTarget", Cdp.params().put("url", "about:blank")
                    .put(BROWSER_CONTEXT_ID, browserContext), null, deadline).path("targetId").asText();
            String session = browser.command("Target.attachToTarget", Cdp.params().put("targetId", target)
                    .put("flatten", true), null, deadline).path("sessionId").asText();
            // the browser says it is Chromium, and dc says it is dc: never one posing as the other
            String agent = (userAgent.isEmpty() ? "" : userAgent + " ") + context.userAgent();
            browser.command("Emulation.setUserAgentOverride", Cdp.params().put("userAgent", agent), session, deadline);
            SessionRedirect redirect = request.redirect().orElse(null);
            if (redirect != null) {
                // the one request the browser reports: a navigation of the page to the redirect with its state
                ObjectNode fetch = Cdp.params();
                fetch.putArray("patterns").addObject().put("urlPattern", redirect.pattern())
                        .put("resourceType", "Document").put("requestStage", "Request");
                browser.command("Fetch.enable", fetch, session, deadline);
            }
            opened = new ChromiumSession(browser, context, browserContext, target, session,
                    product.isEmpty() ? null : product, heard, redirect);
            opened.go(request.url());
            return opened;
        } catch (IOException | InterruptedException | RuntimeException e) {
            if (opened != null) {
                opened.close();
            } else {
                browser.close();
            }
            throw e;
        }
    }

    @Override
    public void go(URI url) throws IOException, InterruptedException {
        step(() -> {
            guard(context, url);
            long deadline = stepDeadline();
            double before = timeOrigin(deadline);
            JsonNode navigated = browser.command("Page.navigate", Cdp.params().put("url", url.toString()), session,
                    deadline);
            String error = navigated.path("errorText").asText("");
            if (!error.isEmpty()) {
                throw new FetchFailedException("The browser could not open a page of the journey: "
                        + printable(error, NOT_A_NAME));
            }
            opened = url;
            // a navigation within the document has no loader, and keeps its document
            boolean sameDocument = !navigated.hasNonNull("loaderId");
            world = 0;
            while (true) {
                if (caught(0) != null) {
                    // the issuer sent the browser on to the redirect at once: the page stays where it was
                    return;
                }
                JsonNode state = state(deadline);
                if (state != null && "complete".equals(state.path(0).asText())
                        && (sameDocument || state.path(3).asDouble() != before)) {
                    failedPage(state);
                    return;
                }
                pause(deadline, "The page of the journey did not load within the time of a step");
            }
        });
    }

    @Override
    public void type(String selector, SecretInput secret) throws IOException, InterruptedException {
        step(() -> {
            long deadline = stepDeadline();
            // the connection is open before the check, so only the one message lies between the check and the typing
            try (TypingConnection typing = TypingConnection.open(browser.webSocket(), target, deadline, heard)) {
                JsonNode focused = run(FOCUS, deadline, selector);
                if (!focused.isArray()) {
                    throw new FetchFailedException(switch (focused.asText()) {
                        case "none" -> "No element matches the selector of a type";
                        case "not-field" -> "The element of a type is no field: an input, a text area or an editable"
                                + " element";
                        case "not-editable" -> "The field of a type is disabled or read-only";
                        case "not-focused" -> "The field of a type does not take the focus";
                        default -> "The browser does not read the selector of a type";
                    });
                }
                // the document is one typed into from here on, whatever follows
                String checked = focused.path(0).asText("");
                double began = focused.path(1).asDouble();
                typedInto.add(began);
                URI origin = origin(checked);
                if (origin == null || !secret.mayGoTo(origin)) {
                    throw new FetchFailedException("The secret of a type may not go to the origin of the page it would"
                            + " be typed into");
                }
                typing.type(secret, deadline);
                typedWhereChecked(checked, began, deadline);
            }
        });
    }

    @Override
    public void click(String selector) throws IOException, InterruptedException {
        step(() -> {
            long deadline = stepDeadline();
            JsonNode at = run(CLICK_AT, deadline, selector);
            if (!at.isArray()) {
                throw new FetchFailedException(switch (at.asText()) {
                    case "none" -> "No element matches the selector of a click";
                    case "hidden" -> "The element of a click is not shown: it has no size";
                    case "covered" -> "The element of a click is covered by another at its middle";
                    default -> "The browser does not read the selector of a click";
                });
            }
            double x = at.path(0).asDouble();
            double y = at.path(1).asDouble();
            mouse("mouseMoved", x, y, 0, deadline);
            mouse("mousePressed", x, y, 1, deadline);
            mouse("mouseReleased", x, y, 0, deadline);
        });
    }

    @Override
    public void select(String selector, String value) throws IOException, InterruptedException {
        step(() -> {
            JsonNode chosen = run(CHOOSE, stepDeadline(), selector, value);
            switch (chosen.asText()) {
                case "ok" -> {
                    // chosen, and the page told
                }
                case "none" -> throw new FetchFailedException("No element matches the selector of a choice");
                case "not-select" -> throw new FetchFailedException("The element of a choice is no select");
                case "no-option" -> throw new FetchFailedException("The select of a choice has no option of its"
                        + " value");
                default -> throw new FetchFailedException("The browser does not read the selector of a choice");
            }
        });
    }

    @Override
    public boolean waitFor(SessionWait until, Duration upTo) throws IOException, InterruptedException {
        boolean[] matched = new boolean[1];
        step(() -> {
            long deadline = System.nanoTime() + upTo.toNanos();
            while (true) {
                if (holds(until)) {
                    matched[0] = true;
                    return;
                }
                if (System.nanoTime() - deadline >= 0) {
                    return;
                }
                Thread.sleep(Duration.ofNanos(Math.clamp(deadline - System.nanoTime(), 0L, POLL)));
            }
        });
        return matched[0];
    }

    // one look at the page: whether the condition of a wait holds
    private boolean holds(SessionWait until) throws IOException, InterruptedException {
        // each look has the time of a step, however little of the wait is left
        JsonNode state = state(stepDeadline());
        if (state != null && "complete".equals(state.path(0).asText())) {
            // a page that failed fails the wait, whatever its URL or text
            failedPage(state);
        }
        JsonNode value = condition(until, stepDeadline());
        if (value != null && value.isTextual()) {
            throw new FetchFailedException("The browser does not read the selector of a wait");
        }
        return value != null && value.isBoolean() && value.asBoolean();
    }

    @Override
    public Optional<URI> waitForRedirect(Duration upTo) throws IOException, InterruptedException {
        if (redirect == null) {
            throw new FetchFailedException("The browser session was opened to catch no redirect");
        }
        URI[] found = new URI[1];
        step(() -> {
            long deadline = System.nanoTime() + upTo.toNanos();
            while (found[0] == null && System.nanoTime() - deadline < 0) {
                found[0] = caught(Math.min(deadline - System.nanoTime(), POLL));
            }
        });
        caught = null;
        return Optional.ofNullable(found[0]);
    }

    // the redirect caught, waiting up to the time given for the browser's next event: each paused navigation is
    // failed, so nothing of it leaves the browser; the first that is the redirect is kept
    private URI caught(long nanos) throws IOException, InterruptedException {
        if (redirect == null || caught != null) {
            return caught;
        }
        for (JsonNode event = browser.event(System.nanoTime() + Math.max(0, nanos)); event != null;
             event = browser.event(System.nanoTime())) {
            if (!"Fetch.requestPaused".equals(event.path("method").asText()) || !session.equals(
                    event.path("sessionId").asText())) {
                continue;
            }
            JsonNode paused = event.path("params");
            browser.command("Fetch.failRequest", Cdp.params().put("requestId", paused.path("requestId").asText())
                    .put("errorReason", "Aborted"), session, stepDeadline());
            URI to = url(paused.path("request").path("url").asText(""), null);
            if (caught == null && to != null && redirect.isIt(to)) {
                caught = to;
            }
        }
        return caught;
    }

    @Override
    public Fetched page() throws IOException, InterruptedException {
        Fetched[] page = new Fetched[1];
        step(() -> {
            if (redirect != null) {
                throw caughtRedirect();
            }
            JsonNode read = run(PAGE, stepDeadline(), typedInto.toArray());
            if (!read.isArray()) {
                throw typedInto();
            }
            byte[] html = read.path(1).asText("").getBytes(StandardCharsets.UTF_8);
            if (html.length > context.maxBodyBytes()) {
                throw new BodyTooLargeException("The page of the journey is larger than the most of a body");
            }
            Map<String, String> details = new LinkedHashMap<>();
            details.put("rendered", "true");
            details.put("engine", Engine.CHROMIUM.written());
            if (product != null) {
                details.put("browser", product);
            }
            page[0] = Fetched.bytes(url(read.path(0).asText("")), OptionalInt.empty(),
                    Map.of("content-type", List.of(TYPE)), TYPE, html, details);
        });
        return page[0];
    }

    @Override
    public List<HttpCookie> cookies(List<URI> origins) throws IOException, InterruptedException {
        List<HttpCookie> cookies = new ArrayList<>();
        step(() -> {
            if (redirect != null) {
                throw caughtRedirect();
            }
            if (!typedInto.isEmpty() && run(TYPED_INTO, stepDeadline(), typedInto.toArray()).asBoolean(true)) {
                throw typedInto();
            }
            JsonNode held = browser.command("Storage.getCookies", Cdp.params().put(BROWSER_CONTEXT_ID,
                    browserContext), null, stepDeadline()).path("cookies");
            long now = System.currentTimeMillis() / 1000;
            for (JsonNode cookie : held) {
                if (origins.stream().anyMatch(origin -> sentTo(cookie, origin))) {
                    HttpCookie taken = cookie(cookie, now);
                    if (taken != null) {
                        cookies.add(taken);
                    }
                }
            }
        });
        return cookies;
    }

    /**
     * Closes the browser ({@code Browser.close}), waits a while for its process to end, and gives its endpoint back.
     */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        browser.close();
    }

    // a step of the session, which stops it when it fails
    private void step(Step step) throws IOException, InterruptedException {
        if (closed || stopped) {
            throw new FetchFailedException("The browser session has stopped");
        }
        try {
            step.run();
        } catch (IOException | InterruptedException | RuntimeException e) {
            stopped = true;
            throw e;
        }
    }

    @FunctionalInterface
    private interface Step {
        void run() throws IOException, InterruptedException;
    }

    // a URL the session opens itself goes only where dc's guard lets it
    private static void guard(FetcherContext context, URI url) throws FetchFailedException {
        if (!url.isAbsolute() || !context.mayReach(url)) {
            throw new FetchFailedException("dc's guard refuses the address of a page of the journey");
        }
    }

    private long stepDeadline() {
        return System.nanoTime() + context.timeout().toNanos();
    }

    // the document, its origin and the focused field after a type are the ones checked before it, or the step fails;
    // a document that is another one is not read either, as the secret may have been typed into it
    private void typedWhereChecked(String checked, double began, long deadline) throws IOException,
            InterruptedException {
        JsonNode after = run(TYPED, deadline);
        double now = after.path(1).asDouble(-1);
        boolean same = Math.abs(now - began) < 0.001;
        if (!same && now >= 0) {
            typedInto.add(now);
        }
        if (!after.isArray() || !same || !checked.equals(after.path(0).asText(null))
                || !after.path(2).asBoolean(false)) {
            throw new FetchFailedException("The page changed while a secret was typed: its document, its origin or"
                    + " the focused field is not the one checked before, and the secret may have gone to it");
        }
    }

    private static FetchFailedException caughtRedirect() {
        return new FetchFailedException("A browser session that catches a login's redirect gives no page and no"
                + " cookies: the person's login is the issuer's");
    }

    private static FetchFailedException typedInto() {
        return new FetchFailedException("The page and the cookies of a session are not read while the top document is"
                + " one a step typed into: a script of the page may have copied what was typed");
    }

    // the origin a function of the session gave, as a URL; null for an opaque origin ("null") or what is not one
    private static URI origin(String origin) {
        if (!origin.startsWith("http://") && !origin.startsWith("https://")) {
            return null;
        }
        try {
            URI url = new URI(origin);
            return url.getHost() == null || url.getRawPath() != null && !url.getRawPath().isEmpty() ? null : url;
        } catch (URISyntaxException _) {
            return null;
        }
    }

    // the condition of a wait: true, false, a code, or null while the page has no document to ask
    private JsonNode condition(SessionWait until, long deadline) throws IOException, InterruptedException {
        try {
            return switch (until) {
                case SessionWait.Url(URI prefix) -> run(AT_URL, deadline, prefix.toString());
                case SessionWait.Text(String text) -> run(HAS_TEXT, deadline, text);
                case SessionWait.Element(String selector) -> run(HAS_ELEMENT, deadline, selector);
            };
        } catch (Cdp.Refused _) {
            // between two documents
            return null;
        }
    }

    // the state of the document: [readyState, status, error page, time origin], or null between two documents
    private JsonNode state(long deadline) throws IOException, InterruptedException {
        try {
            return run(STATE, deadline);
        } catch (Cdp.Refused _) {
            return null;
        }
    }

    private double timeOrigin(long deadline) throws IOException, InterruptedException {
        JsonNode state = state(deadline);
        return state == null ? -1 : state.path(3).asDouble();
    }

    // a document the browser could not load, or one that answered a failure, fails the step that waits on it
    private static void failedPage(JsonNode state) throws FetchFailedException {
        if (state.path(2).asBoolean(false)) {
            throw new FetchFailedException("The browser could not load a page of the journey: it was refused or could"
                    + " not be reached");
        }
        int status = state.path(1).asInt(0);
        if (status >= 400) {
            throw new FetchFailedException("A page of the journey answered " + status);
        }
    }

    private void pause(long deadline, String late) throws IOException, InterruptedException {
        long left = deadline - System.nanoTime();
        if (left <= 0) {
            throw new FetchFailedException(late);
        }
        Thread.sleep(Duration.ofNanos(Math.min(POLL, left)));
    }

    // a function of the session's, run in its own world of the page's document with the arguments as values; the
    // world is made again when the document has changed
    private JsonNode run(String function, long deadline, Object... arguments) throws IOException,
            InterruptedException {
        for (int attempt = 0; ; attempt++) {
            if (world == 0) {
                world = browser.command("Page.createIsolatedWorld", Cdp.params().put("frameId", target)
                        .put("worldName", WORLD).put("grantUniveralAccess", false), session, deadline)
                        .path("executionContextId").asInt();
            }
            ObjectNode call = Cdp.params().put("functionDeclaration", function).put("executionContextId", world)
                    .put("returnByValue", true).put("awaitPromise", false);
            ArrayNode values = call.putArray("arguments");
            for (Object argument : arguments) {
                switch (argument) {
                    case Double number -> values.addObject().put(VALUE, number);
                    default -> values.addObject().put(VALUE, argument.toString());
                }
            }
            JsonNode answer;
            try {
                answer = browser.command("Runtime.callFunctionOn", call, session, deadline);
            } catch (Cdp.Refused refused) {
                // the world went with its document
                world = 0;
                if (attempt > 0) {
                    throw refused;
                }
                continue;
            }
            if (answer.has("exceptionDetails")) {
                throw new FetchFailedException("A step of the journey failed in the browser");
            }
            return answer.path("result").path(VALUE);
        }
    }

    private void mouse(String type, double x, double y, int buttons, long deadline) throws IOException,
            InterruptedException {
        ObjectNode event = Cdp.params().put("type", type).put("x", x).put("y", y).put("buttons", buttons);
        if (!"mouseMoved".equals(type)) {
            event.put("button", "left").put("clickCount", 1);
        }
        browser.command("Input.dispatchMouseEvent", event, session, deadline);
    }

    private URI url(String href) {
        return url(href, opened);
    }

    // a URL the browser gave; one Java does not read is the given one
    private static URI url(String href, URI otherwise) {
        try {
            return new URI(href);
        } catch (URISyntaxException _) {
            return otherwise;
        }
    }

    // whether the browser would send a cookie to an origin: its domain (the host alone when the browser holds it
    // without a leading dot) and, when Secure, https
    private static boolean sentTo(JsonNode cookie, URI origin) {
        String host = origin.getHost() == null ? "" : origin.getHost().toLowerCase(Locale.ROOT);
        String domain = cookie.path("domain").asText("").toLowerCase(Locale.ROOT);
        if (host.isEmpty() || domain.isEmpty()) {
            return false;
        }
        boolean matches = domain.startsWith(".")
                ? host.equals(domain.substring(1)) || host.endsWith(domain)
                : host.equals(domain);
        return matches && (!cookie.path("secure").asBoolean(false) || "https".equalsIgnoreCase(origin.getScheme()));
    }

    // a cookie as the browser holds it, its domain as the browser writes it (a leading dot for a domain cookie), and
    // its end as a most age; null for one Java cannot hold
    private static HttpCookie cookie(JsonNode held, long now) {
        HttpCookie cookie;
        try {
            cookie = new HttpCookie(held.path("name").asText(), held.path(VALUE).asText(""));
        } catch (IllegalArgumentException _) {
            return null;
        }
        cookie.setVersion(0);
        cookie.setDomain(held.path("domain").asText());
        cookie.setPath(held.path("path").asText("/"));
        cookie.setSecure(held.path("secure").asBoolean(false));
        cookie.setHttpOnly(held.path("httpOnly").asBoolean(false));
        boolean forTheSession = held.path("session").asBoolean(false) || held.path("expires").asDouble(-1) < 0;
        cookie.setMaxAge(forTheSession ? -1 : Math.max(0, (long) held.path("expires").asDouble() - now));
        return cookie;
    }

    // what the browser says, without what the pattern matches and at most 64 characters: an error's name or the
    // browser's, never a URL
    private static String printable(String text, String notKept) {
        String kept = text.replaceAll(notKept, "");
        return kept.length() > 64 ? kept.substring(0, 64) : kept;
    }
}
