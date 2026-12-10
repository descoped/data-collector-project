package io.descoped.dc.fetcher.browser.simulator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.undertow.Handlers;
import io.undertow.Undertow;
import io.undertow.util.Headers;
import io.undertow.websockets.core.AbstractReceiveListener;
import io.undertow.websockets.core.BufferedTextMessage;
import io.undertow.websockets.core.WebSocketChannel;
import io.undertow.websockets.core.WebSockets;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A Chromium that speaks the part of the Chrome DevTools Protocol a journey's browser session uses, over a WebSocket on
 * this machine: the tests of a journey run against it with no container. Its site is scripted, not fetched: each page
 * is a URL with its HTML, the cookies it sets when it loads, what a click on a selector opens, and the page it moves to
 * by itself after a while, as a person who approves a login in an app makes it move. No JavaScript runs: the functions
 * a session runs in the page are known by what they do, and a selector is matched against the page's HTML as
 * {@link #matches} says.
 * <p>
 * It is one browser, as {@code chromedp/headless-shell} is in a container: its DevTools server ({@code /json/version})
 * names the WebSocket of the browser, a session makes its browser context, and {@code Browser.close} ends the browser,
 * whose next start is fresh, as an orchestrator starts it again: no browser context, no cookie, a new WebSocket. A
 * connection to the page's own WebSocket ({@code /devtools/page/<target>}) types ({@code Input.insertText}) into the
 * field a session focused, as a journey's typing connection does; a page that leaks what is typed copies it into its
 * HTML, as a script of a login page may, and one may move the focus or open another page as soon as a field takes it
 * ({@link Page#movesFocusTo}, {@link Page#opensOnFocus}). A command it does not know is refused. It keeps every command it was sent
 * ({@link #commands()}), the URLs it opened, what was clicked, chosen and typed, and the proxy and the
 * {@code User-Agent} a session set.
 * <p>
 * A page may be made when its URL is opened ({@link #route}), as an issuer's login page that holds what its URL asks.
 * {@code Fetch.enable} takes one pattern, matched as Chromium's ({@link #globMatches}): a navigation it matches is not
 * opened, the page stays, and the connection that enabled it is sent {@code Fetch.requestPaused}; the URLs it paused
 * ({@link #caught()}) and the requests failed ({@link #failed()}) are kept.
 */
public final class ScriptedChromium implements AutoCloseable {

    /**
     * The product the browser tells ({@code Browser.getVersion}).
     */
    public static final String PRODUCT = "HeadlessChrome/1.0 (scripted)";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BROWSER_PATH = "/devtools/browser/";
    private static final String PAGE_PATH = "/devtools/page/";
    private static final String TARGET = "TID-1";
    private static final String SESSION = "SID-1";
    private static final Pattern START_TAG = Pattern.compile("<([a-zA-Z][a-zA-Z0-9-]*)((?:\\s[^>]*)?)>");
    private static final Pattern ATTRIBUTE = Pattern.compile("([a-zA-Z_:][a-zA-Z0-9_:.-]*)\\s*=\\s*\"([^\"]*)\"");
    private static final Pattern SELECTOR = Pattern.compile("([a-zA-Z][a-zA-Z0-9-]*)?(?:#([A-Za-z0-9_-]+))?"
            + "(?:\\.([A-Za-z0-9_-]+))?(?:\\[([a-zA-Z_:][a-zA-Z0-9_:.-]*)=[\"']?([^\"'\\]]*)[\"']?])?");
    private static final Pattern OPTION = Pattern.compile("<option\\s[^>]*value=\"([^\"]*)\"");
    // the first field of a page with an id
    private static final Pattern FIRST_FIELD = Pattern.compile("<(?:input|textarea)\\s[^>]*id=\"([A-Za-z0-9_-]+)\"");

    private final Undertow server;
    private final int port;
    private final Map<String, Page> site = new LinkedHashMap<>();
    // the pages made when they are opened, by the prefix of their URLs
    private final Map<String, Function<URI, Page>> routes = new LinkedHashMap<>();
    private final List<String> caught = Collections.synchronizedList(new ArrayList<>());
    private final List<String> failed = Collections.synchronizedList(new ArrayList<>());
    private final List<String> commands = Collections.synchronizedList(new ArrayList<>());
    private final List<String> opened = Collections.synchronizedList(new ArrayList<>());
    private final List<String> clicked = Collections.synchronizedList(new ArrayList<>());
    private final List<String> chosen = Collections.synchronizedList(new ArrayList<>());
    private final List<String> typed = Collections.synchronizedList(new ArrayList<>());
    private final ScheduledExecutorService later = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().name("scripted-chromium").factory());
    // the browser as it runs now: started again, fresh, after Browser.close
    private Browser browser = new Browser(1);
    private int starts = 1;
    private int closes;
    private String proxy;
    private String userAgent;

    /**
     * A page of the scripted site.
     *
     * @param url     its URL
     * @param status  the status of its answer
     * @param html    its HTML
     * @param cookies the cookies it sets when it loads
     * @param clicks  what a click on a selector opens, a URL, by the selector as the session gives it
     * @param after   the URL the page moves to by itself, or {@code null}
     * @param delay   how long after it loads it moves there
     * @param leaks   whether it copies what is typed into its HTML, as a script of a login page may
     * @param focus   what the page does at once when a field takes the focus: nothing, open a URL, or move the focus
     *                to another field
     */
    public record Page(String url, int status, String html, List<Cookie> cookies, Map<String, String> clicks,
                       String after, Duration delay, boolean leaks, OnFocus focus) {

        /**
         * Checks the page, and copies its lists.
         */
        public Page {
            Objects.requireNonNull(url, "url");
            Objects.requireNonNull(html, "html");
            cookies = List.copyOf(cookies);
            clicks = Collections.unmodifiableMap(new LinkedHashMap<>(clicks));
            Objects.requireNonNull(focus, "focus");
        }

        /**
         * A page that answers {@code 200} with its HTML.
         *
         * @param url  its URL
         * @param html its HTML
         * @return the page
         */
        public static Page of(String url, String html) {
            return new Page(url, 200, html, List.of(), Map.of(), null, Duration.ZERO, false, OnFocus.NOTHING);
        }

        /**
         * The page with a cookie it sets when it loads.
         *
         * @param cookie the cookie
         * @return the page
         */
        public Page cookie(Cookie cookie) {
            List<Cookie> more = new ArrayList<>(cookies);
            more.add(cookie);
            return new Page(url, status, html, more, clicks, after, delay, leaks, focus);
        }

        /**
         * The page where a click on a selector opens a URL.
         *
         * @param selector the selector, as the session gives it
         * @param target   the URL, absolute or relative to the page's
         * @return the page
         */
        public Page onClick(String selector, String target) {
            Map<String, String> more = new LinkedHashMap<>(clicks);
            more.put(selector, target);
            return new Page(url, status, html, cookies, more, after, delay, leaks, focus);
        }

        /**
         * The page that moves to a URL by itself a while after it loads.
         *
         * @param wait   the while
         * @param target the URL, absolute or relative to the page's
         * @return the page
         */
        public Page movesAfter(Duration wait, String target) {
            return new Page(url, status, html, cookies, clicks, target, wait, leaks, focus);
        }

        /**
         * The page that copies what is typed into it into its HTML, an element with it as its text and as an attribute,
         * as a script of a login page may.
         *
         * @return the page
         */
        public Page leaksWhatIsTyped() {
            return new Page(url, status, html, cookies, clicks, after, delay, true, focus);
        }

        /**
         * The page that opens a URL as soon as a field takes the focus, before what is typed comes: the page it opens
         * has its first field focused, as a field with {@code autofocus} is.
         *
         * @param target the URL, absolute or relative to the page's
         * @return the page
         */
        public Page opensOnFocus(String target) {
            return new Page(url, status, html, cookies, clicks, after, delay, leaks, new OnFocus(target, null));
        }

        /**
         * The page that moves the focus to another field as soon as a field takes it, before what is typed comes.
         *
         * @param selector the other field, as a session would select it
         * @return the page
         */
        public Page movesFocusTo(String selector) {
            return new Page(url, status, html, cookies, clicks, after, delay, leaks, new OnFocus(null, selector));
        }
    }

    /**
     * What a page does when a field takes the focus: nothing, open a URL, or move the focus to another field.
     *
     * @param opens   the URL it opens, or {@code null}
     * @param movesTo the field it moves the focus to, or {@code null}
     */
    public record OnFocus(String opens, String movesTo) {

        /**
         * Nothing.
         */
        public static final OnFocus NOTHING = new OnFocus(null, null);
    }

    /**
     * A cookie a page sets, as the browser holds it: a domain with a leading dot is the domain's, one without the
     * host's alone.
     *
     * @param name     its name
     * @param value    its value
     * @param domain   its domain
     * @param path     its path
     * @param secure   whether it goes over {@code https} only
     * @param httpOnly whether scripts do not see it
     * @param expires  when it ends, in seconds since the epoch, or {@code -1} for the session
     */
    public record Cookie(String name, String value, String domain, String path, boolean secure, boolean httpOnly,
                         double expires) {

        /**
         * A cookie of a host alone, for the session, secure and HTTP only.
         *
         * @param name  its name
         * @param value its value
         * @param host  the host
         * @return the cookie
         */
        public static Cookie of(String name, String value, String host) {
            return new Cookie(name, value, host, "/", true, true, -1);
        }
    }

    private ScriptedChromium() {
        server = Undertow.builder().addHttpListener(0, "127.0.0.1")
                .setHandler(Handlers.path()
                        .addExactPath("/json/version", exchange -> {
                            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "application/json");
                            exchange.getResponseSender().send(JSON.createObjectNode()
                                    .put("Browser", PRODUCT)
                                    .put("webSocketDebuggerUrl", "ws://127.0.0.1:" + port() + BROWSER_PATH
                                            + "BID-" + started()).toString());
                        })
                        .addPrefixPath(PAGE_PATH + TARGET, Handlers.websocket((_, channel) -> {
                            Connection connection = new Connection(channel, true);
                            channel.addCloseTask(_ -> connection.closed());
                            channel.getReceiveSetter().set(new AbstractReceiveListener() {
                                @Override
                                protected void onFullTextMessage(WebSocketChannel from, BufferedTextMessage message) {
                                    connection.command(message.getData());
                                }
                            });
                            channel.resumeReceives();
                        }))
                        .addPrefixPath(BROWSER_PATH, Handlers.websocket((_, channel) -> {
                            Connection connection = new Connection(channel, false);
                            channel.addCloseTask(_ -> connection.closed());
                            channel.getReceiveSetter().set(new AbstractReceiveListener() {
                                @Override
                                protected void onFullTextMessage(WebSocketChannel from, BufferedTextMessage message) {
                                    connection.command(message.getData());
                                }
                            });
                            channel.resumeReceives();
                        })))
                .build();
        server.start();
        port = ((InetSocketAddress) server.getListenerInfo().getFirst().getAddress()).getPort();
    }

    /**
     * Starts the browser, with no page.
     *
     * @return the browser, to close when the test is done
     */
    public static ScriptedChromium start() {
        return new ScriptedChromium();
    }

    private int port() {
        return port;
    }

    private synchronized int started() {
        return starts;
    }

    /**
     * The endpoint of its DevTools server, as the operator names it.
     *
     * @return the {@code http} URL
     */
    public URI endpoint() {
        return URI.create("http://127.0.0.1:" + port);
    }

    /**
     * Serves a page; one of the same URL is replaced.
     *
     * @param page the page
     * @return this browser
     */
    public synchronized ScriptedChromium serve(Page page) {
        site.put(page.url(), page);
        return this;
    }

    /**
     * Makes the page of each URL that starts with a prefix when it is opened, as an identity provider's page that
     * holds what the URL asks; a URL served with {@link #serve} is that page.
     *
     * @param prefix the prefix
     * @param pages  the page of a URL, or {@code null} for a page that answers 404
     * @return this browser
     */
    public synchronized ScriptedChromium route(String prefix, Function<URI, Page> pages) {
        routes.put(prefix, pages);
        return this;
    }

    /**
     * The URLs of the navigations the pattern of {@code Fetch.enable} paused, in order: the page stayed where it was,
     * and the URL was not opened.
     *
     * @return the URLs
     */
    public List<String> caught() {
        synchronized (caught) {
            return List.copyOf(caught);
        }
    }

    /**
     * The ids of the paused requests the session failed ({@code Fetch.failRequest}), each with its reason.
     *
     * @return the ids and reasons, as {@code id=reason}
     */
    public List<String> failed() {
        synchronized (failed) {
            return List.copyOf(failed);
        }
    }

    /**
     * Whether a URL matches a pattern of {@code Fetch.enable} as Chromium's does: {@code *} any number of characters,
     * {@code ?} one, and a backslash escapes the next.
     *
     * @param pattern the pattern
     * @param url     the URL
     * @return whether it matches
     */
    public static boolean globMatches(String pattern, String url) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '\\' && i + 1 < pattern.length()) {
                regex.append(Pattern.quote(String.valueOf(pattern.charAt(++i))));
            } else if (c == '*') {
                regex.append(".*");
            } else if (c == '?') {
                regex.append('.');
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(regex.toString(), Pattern.DOTALL).matcher(url).matches();
    }

    /**
     * The methods of the commands the sessions sent, in the order they came.
     *
     * @return a copy
     */
    public List<String> commands() {
        synchronized (commands) {
            return List.copyOf(commands);
        }
    }

    /**
     * The URLs the sessions opened ({@code Page.navigate}), and those a click or the page itself moved to, in order.
     *
     * @return a copy
     */
    public List<String> opened() {
        synchronized (opened) {
            return List.copyOf(opened);
        }
    }

    /**
     * The selectors clicked, in order.
     *
     * @return a copy
     */
    public List<String> clicked() {
        synchronized (clicked) {
            return List.copyOf(clicked);
        }
    }

    /**
     * What was chosen, as {@code selector=value}, in order.
     *
     * @return a copy
     */
    public List<String> chosen() {
        synchronized (chosen) {
            return List.copyOf(chosen);
        }
    }

    /**
     * What was typed, as {@code selector=text}, in order: the selector a session focused, and the text the typing
     * connection gave.
     *
     * @return a copy
     */
    public List<String> typed() {
        synchronized (typed) {
            return List.copyOf(typed);
        }
    }

    /**
     * How many times a session ended the browser ({@code Browser.close}).
     *
     * @return the count
     */
    public synchronized int closes() {
        return closes;
    }

    /**
     * The proxy the last browser context goes out through, as a session set it.
     *
     * @return the proxy, or {@code null}
     */
    public synchronized String proxy() {
        return proxy;
    }

    /**
     * The {@code User-Agent} the last session set.
     *
     * @return it, or {@code null}
     */
    public synchronized String userAgent() {
        return userAgent;
    }

    // the origin of a URL, as a page's location gives it
    private static String origin(String url) {
        URI at = URI.create(url);
        return at.getScheme() + "://" + at.getRawAuthority();
    }

    /**
     * Whether a selector matches an element of the HTML: a tag, an {@code #id}, a {@code .class} and one
     * {@code [attribute=value]}, each optional and in that order, matched against the start tags; nothing more.
     *
     * @param html     the HTML
     * @param selector the selector
     * @return {@code true} when it matches one
     */
    public static boolean matches(String html, String selector) {
        Matcher parts = SELECTOR.matcher(selector.strip());
        if (!parts.matches()) {
            return false;
        }
        Matcher tags = START_TAG.matcher(html);
        while (tags.find()) {
            Map<String, String> attributes = new LinkedHashMap<>();
            Matcher attribute = ATTRIBUTE.matcher(tags.group(2));
            while (attribute.find()) {
                attributes.put(attribute.group(1).toLowerCase(Locale.ROOT), attribute.group(2));
            }
            boolean tag = parts.group(1) == null || parts.group(1).equalsIgnoreCase(tags.group(1));
            boolean id = parts.group(2) == null || parts.group(2).equals(attributes.get("id"));
            boolean css = parts.group(3) == null || List.of(attributes.getOrDefault("class", "").split("\\s+"))
                    .contains(parts.group(3));
            boolean pair = parts.group(4) == null || parts.group(5).equals(attributes.get(
                    parts.group(4).toLowerCase(Locale.ROOT)));
            if (tag && id && css && pair) {
                return true;
            }
        }
        return false;
    }

    /**
     * Stops the browser and closes its connections.
     */
    @Override
    public void close() {
        later.shutdownNow();
        server.stop();
    }

    // the browser between two starts: its contexts, its page, its cookies
    private final class Browser {
        private final int start;
        private final List<String> contexts = new ArrayList<>();
        private final Map<String, Cookie> cookies = new LinkedHashMap<>();
        private String url = "about:blank";
        private int status = 200;
        private String html = "<html><head></head><body></body></html>";
        // the document now, counted from 1; a world belongs to the document it was made in
        private int document = 1;
        private final Map<Integer, Integer> worlds = new LinkedHashMap<>();
        private String located;
        private String focused;
        // the field a session's function focused, kept in the session's world of the document
        private String marked;
        // whether the page being opened was opened by a field taking the focus, and has its first field focused
        private boolean opensFocused;
        // the pattern of Fetch.enable, and the connection that enabled it, which is told of a navigation it pauses
        private String pattern;
        private Connection fetching;
        private int paused;

        Browser(int start) {
            this.start = start;
        }

        // opens a URL: a navigation the pattern of Fetch.enable matches is paused and reported, and the page stays;
        // else the scripted page, or a page that answers 404
        void open(String target) {
            if (pattern != null && fetching != null && globMatches(pattern, target)) {
                caught.add(target);
                ObjectNode event = JSON.createObjectNode().put("method", "Fetch.requestPaused")
                        .put("sessionId", SESSION);
                ObjectNode params = event.putObject("params").put("requestId", "interception-job-" + (++paused) + ".0")
                        .put("frameId", TARGET).put("resourceType", "Document");
                params.putObject("request").put("url", target).put("method", "GET").putObject("headers");
                fetching.send(event);
                return;
            }
            opened.add(target);
            Page page = page(target);
            url = target;
            document++;
            located = null;
            focused = null;
            marked = null;
            if (page == null) {
                status = 404;
                html = "<html><head></head><body>Not Found</body></html>";
                return;
            }
            status = page.status();
            html = page.html();
            Matcher field = FIRST_FIELD.matcher(html);
            if (opensFocused && field.find()) {
                focused = "#" + field.group(1);
            }
            page.cookies().forEach(cookie -> cookies.put(cookie.name() + " " + cookie.domain() + " " + cookie.path(),
                    cookie));
            if (page.after() != null) {
                int now = document;
                String next = URI.create(target).resolve(page.after()).toString();
                later.schedule(() -> {
                    synchronized (ScriptedChromium.this) {
                        if (browser == this && document == now) {
                            open(next);
                        }
                    }
                }, page.delay().toNanos(), TimeUnit.NANOSECONDS);
            }
        }
    }

    // the page of a URL: the one served at it, or the one a route makes for it
    private Page page(String url) {
        Page page = site.get(url);
        if (page != null) {
            return page;
        }
        for (Map.Entry<String, Function<URI, Page>> route : routes.entrySet()) {
            if (url.startsWith(route.getKey())) {
                Page made = route.getValue().apply(URI.create(url));
                if (made != null) {
                    // kept, so that its clicks and its leaks are the same page's
                    site.put(url, made);
                }
                return made;
            }
        }
        return null;
    }

    // one connection to the browser; its commands are answered in order, on a thread of its own
    private final class Connection {

        private final WebSocketChannel channel;
        // a connection to the page's WebSocket, not the browser's
        private final boolean ofPage;
        private final ExecutorService thread = Executors.newSingleThreadExecutor(
                Thread.ofVirtual().name("scripted-chromium-connection").factory());
        private volatile boolean closed;

        Connection(WebSocketChannel channel, boolean page) {
            this.channel = channel;
            this.ofPage = page;
        }

        void closed() {
            closed = true;
            thread.shutdown();
        }

        void command(String text) {
            try {
                thread.execute(() -> {
                    try {
                        handle(JSON.readTree(text));
                    } catch (IOException e) {
                        throw new IllegalStateException("not a command", e);
                    }
                });
            } catch (RejectedExecutionException _) {
                // the connection was closed
            }
        }

        private void handle(JsonNode command) {
            long id = command.path("id").asLong();
            String method = command.path("method").asText();
            JsonNode params = command.path("params");
            commands.add(method);
            ObjectNode result = JSON.createObjectNode();
            synchronized (ScriptedChromium.this) {
                Browser now = browser;
                switch (method) {
                    case "Browser.getVersion" -> result.put("product", PRODUCT).put("protocolVersion", "1.3")
                            .put("userAgent", "Mozilla/5.0 (X11; Linux x86_64) " + PRODUCT);
                    case "Target.getBrowserContexts" -> {
                        ArrayNode ids = result.putArray("browserContextIds");
                        now.contexts.forEach(ids::add);
                    }
                    case "Target.createBrowserContext" -> {
                        String context = "CTX-" + now.start + "-" + (now.contexts.size() + 1);
                        now.contexts.add(context);
                        proxy = params.path("proxyServer").asText(null);
                        result.put("browserContextId", context);
                    }
                    case "Browser.setDownloadBehavior" -> {
                        // nothing is downloaded
                    }
                    case "Target.createTarget" -> result.put("targetId", TARGET);
                    case "Target.attachToTarget" -> result.put("sessionId", SESSION);
                    // on a connection to the page alone, as Chromium takes it without a session
                    case "Input.insertText" -> {
                        if (!ofPage || now.focused == null) {
                            error(id, -32000, "No element has the focus");
                            return;
                        }
                        String text = params.path("text").asText();
                        typed.add(now.focused + "=" + text);
                        Page page = page(now.url);
                        if (page != null && page.leaks()) {
                            now.html = now.html.replace("</body>", "<p id=\"copy\" data-copy=\"" + text + "\">"
                                    + text + "</p></body>");
                        }
                    }
                    case "Emulation.setUserAgentOverride" -> userAgent = params.path("userAgent").asText(null);
                    case "Fetch.enable" -> {
                        now.pattern = params.path("patterns").path(0).path("urlPattern").asText(null);
                        now.fetching = this;
                    }
                    case "Fetch.failRequest" -> failed.add(params.path("requestId").asText() + "="
                            + params.path("errorReason").asText());
                    case "Page.navigate" -> {
                        now.open(params.path("url").asText());
                        result.put("frameId", TARGET).put("loaderId", "LID-" + now.document);
                    }
                    case "Page.createIsolatedWorld" -> {
                        int world = 100 + now.worlds.size() + 1;
                        now.worlds.put(world, now.document);
                        result.put("executionContextId", world);
                    }
                    case "Runtime.callFunctionOn" -> {
                        Integer of = now.worlds.get(params.path("executionContextId").asInt());
                        if (of == null || of != now.document) {
                            error(id, -32000, "Cannot find context with specified id");
                            return;
                        }
                        List<JsonNode> arguments = new ArrayList<>();
                        params.path("arguments").forEach(argument -> arguments.add(argument.path("value")));
                        result.set("result", JSON.createObjectNode().set("value", function(now,
                                params.path("functionDeclaration").asText(), arguments)));
                    }
                    case "Input.dispatchMouseEvent" -> {
                        if ("mouseReleased".equals(params.path("type").asText()) && now.located != null) {
                            String selector = now.located;
                            clicked.add(selector);
                            Page page = page(now.url);
                            String target = page == null ? null : page.clicks().get(selector);
                            if (target != null) {
                                now.open(URI.create(now.url).resolve(target).toString());
                            }
                        }
                    }
                    case "Storage.getCookies" -> {
                        ArrayNode held = result.putArray("cookies");
                        now.cookies.values().forEach(cookie -> held.addObject().put("name", cookie.name())
                                .put("value", cookie.value()).put("domain", cookie.domain())
                                .put("path", cookie.path()).put("secure", cookie.secure())
                                .put("httpOnly", cookie.httpOnly()).put("session", cookie.expires() < 0)
                                .put("expires", cookie.expires()));
                    }
                    case "Browser.close" -> {
                        closes++;
                        starts++;
                        browser = new Browser(starts);
                        answer(id, result);
                        // a close frame before the end of the connection: the JDK's WebSocket may not see a bare end
                        // for a while, and the session waits for it, up to ten seconds
                        try {
                            WebSockets.sendCloseBlocking(1001, null, channel);
                            channel.close();
                        } catch (IOException _) {
                            // closed already
                        }
                        return;
                    }
                    default -> {
                        error(id, -32601, "'" + method + "' wasn't found");
                        return;
                    }
                }
            }
            answer(id, result);
        }

        // what a function of the session gives, known by what it does
        private JsonNode function(Browser now, String declaration, List<JsonNode> values) {
            List<String> arguments = values.stream().map(JsonNode::asText).toList();
            // a document typed into is named by the time it began, which is its count here
            boolean typedInto = values.stream().anyMatch(value -> value.isNumber()
                    && Math.abs(value.asDouble() - now.document) < 0.001);
            if (declaration.contains("outerHTML")) {
                return typedInto ? JSON.getNodeFactory().textNode("typed")
                        : JSON.createArrayNode().add(now.url).add("<!DOCTYPE html>" + now.html);
            }
            if (declaration.contains("typed.some")) {
                return JSON.getNodeFactory().booleanNode(typedInto);
            }
            if (declaration.contains(".focus()")) {
                if (!matches(now.html, arguments.getFirst())) {
                    return JSON.getNodeFactory().textNode("none");
                }
                now.focused = arguments.getFirst();
                now.marked = arguments.getFirst();
                ArrayNode focused = JSON.createArrayNode().add(origin(now.url)).add((double) now.document);
                // what the page does once the field has the focus, before anything else comes
                Page page = site.get(now.url);
                OnFocus focus = page == null ? OnFocus.NOTHING : page.focus();
                if (focus.movesTo() != null) {
                    now.focused = focus.movesTo();
                } else if (focus.opens() != null) {
                    now.opensFocused = true;
                    now.open(URI.create(now.url).resolve(focus.opens()).toString());
                    now.opensFocused = false;
                }
                return focused;
            }
            if (declaration.contains("typedField")) {
                String field = now.marked;
                now.marked = null;
                return JSON.createArrayNode().add(origin(now.url)).add((double) now.document)
                        .add(field != null && field.equals(now.focused));
            }
            if (declaration.contains("readyState")) {
                return JSON.createArrayNode().add("complete").add(now.status).add(false).add((double) now.document);
            }
            if (declaration.contains("location.href.startsWith")) {
                return JSON.getNodeFactory().booleanNode(now.url.startsWith(arguments.getFirst()));
            }
            if (declaration.contains("textContent.includes")) {
                String text = now.html.replaceAll("<[^>]*>", "");
                return JSON.getNodeFactory().booleanNode(text.contains(arguments.getFirst()));
            }
            if (declaration.contains("elementFromPoint")) {
                if (!matches(now.html, arguments.getFirst())) {
                    return JSON.getNodeFactory().textNode("none");
                }
                now.located = arguments.getFirst();
                return JSON.createArrayNode().add(10.5).add(20.5);
            }
            if (declaration.contains("HTMLSelectElement")) {
                String selector = arguments.getFirst();
                if (!matches(now.html, selector)) {
                    return JSON.getNodeFactory().textNode("none");
                }
                if (!selector.startsWith("select") && !now.html.contains("<select")) {
                    return JSON.getNodeFactory().textNode("not-select");
                }
                Matcher options = OPTION.matcher(now.html);
                while (options.find()) {
                    if (options.group(1).equals(arguments.get(1))) {
                        chosen.add(selector + "=" + arguments.get(1));
                        return JSON.getNodeFactory().textNode("ok");
                    }
                }
                return JSON.getNodeFactory().textNode("no-option");
            }
            if (declaration.contains("querySelector")) {
                return JSON.getNodeFactory().booleanNode(matches(now.html, arguments.getFirst()));
            }
            throw new IllegalStateException("The scripted browser does not know the function");
        }

        private void answer(long id, ObjectNode result) {
            ObjectNode message = JSON.createObjectNode().put("id", id);
            message.set("result", result);
            send(message);
        }

        private void error(long id, int code, String text) {
            ObjectNode message = JSON.createObjectNode().put("id", id);
            message.putObject("error").put("code", code).put("message", text);
            send(message);
        }

        void send(ObjectNode message) {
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
