package io.descoped.dc.test.simulator;

import io.descoped.dc.test.server.TestUriResolver;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.zip.GZIPOutputStream;

/**
 * A web site a test lays out for a crawl, served under {@code /simulated/site/<host>/}: pages and files of any kind,
 * {@code robots.txt} files, sitemaps (an index, a {@code urlset}, a plain list, gzip), any status, redirects and stubs,
 * on several hosts. The host mapping ({@link #hostMapping}) sends each origin of a test to the site under its host, so
 * the crawl's requests reach it as they would reach the hosts.
 * <p>
 * A URL is answered with the answers the test gave it, in order, and the last again once they are used: so a page can
 * be a stub once and then itself. A URL the test gave nothing answers {@code 404}. An answer {@code 200} with an
 * {@code ETag} or a {@code Last-Modified} ({@link Page#with}) is answered {@code 304}, with its headers and no body, to
 * a request whose {@code If-None-Match} is that {@code ETag}, or, without an {@code If-None-Match}, whose
 * {@code If-Modified-Since} is that {@code Last-Modified} (RFC 9110 13.2). The site keeps every request it got,
 * in order, as its method and its URL ({@link #requests()}), and the headers of each, and tells a listener of each
 * request before it answers it ({@link #onRequest}).
 * <p>
 * The state is shared by every test in the JVM, which is safe while test classes run one at a time: a test calls
 * {@link #reset()} before it lays out the site.
 */
public final class SimulatedSite implements SimulatedSource {

    /**
     * The site's name, its path under {@code /simulated}.
     */
    public static final String NAME = "site";

    private final Map<String, List<Page>> pages = new ConcurrentHashMap<>();
    private final Map<String, Integer> served = new LinkedHashMap<>();
    private final List<Request> requests = new ArrayList<>();
    private final Object lock = new Object();
    private volatile Consumer<Request> listener;

    SimulatedSite() {
    }

    /**
     * Forgets the pages, the requests and the listener.
     */
    public void reset() {
        listener = null;
        pages.clear();
        synchronized (lock) {
            served.clear();
            requests.clear();
        }
    }

    /**
     * Forgets the requests and how many times each URL was answered; the pages stay.
     */
    public void forgetRequests() {
        synchronized (lock) {
            served.clear();
            requests.clear();
        }
    }

    /**
     * Gives a URL its answers: the first to its first request, and so on, the last to every request after.
     *
     * @param url     the absolute URL, as the crawl requests it: {@code https://www.site.test/a}
     * @param answers the answers, at least one
     * @return this site
     */
    public SimulatedSite serve(String url, Page... answers) {
        if (answers.length == 0) {
            throw new IllegalArgumentException("A URL has an answer at least");
        }
        pages.put(url, List.of(answers));
        return this;
    }

    /**
     * Tells a listener of each request the site gets, after it is kept and before it is answered: a test can stop a
     * run at a request of its choice. It runs on the thread that serves the request, and what it throws ends that
     * request's handling with an error. {@link #reset()} forgets it.
     *
     * @param listener the listener, or {@code null} for none
     * @return this site
     */
    public SimulatedSite onRequest(Consumer<Request> listener) {
        this.listener = listener;
        return this;
    }

    /**
     * The requests the site got since the last {@link #reset()}, in order, each as its method and its URL, such as
     * {@code GET https://www.site.test/robots.txt}.
     *
     * @return the requests
     */
    public List<String> requests() {
        synchronized (lock) {
            return requests.stream().map(Request::line).toList();
        }
    }

    /**
     * The requests with their headers and when each came.
     *
     * @return the requests
     */
    public List<Request> received() {
        synchronized (lock) {
            return List.copyOf(requests);
        }
    }

    /**
     * The host mapping of the origins of a test: each sent to the site under its host. Every origin is {@code https}.
     *
     * @param testServer the test server
     * @param origins    the origins, such as {@code https://www.site.test}
     * @return the pairs of {@code data.collector.http.hostMapping}, joined with {@code ;}
     */
    public static String hostMapping(TestUriResolver testServer, String... origins) {
        return Arrays.stream(origins)
                .map(origin -> origin + "=" + Simulator.baseURL(testServer, NAME) + "/"
                        + origin.substring(origin.indexOf("://") + 3))
                .collect(Collectors.joining(";"));
    }

    @Override
    public void handle(HttpServerExchange exchange, String path) throws IOException {
        exchange.getInputStream().readAllBytes();
        int slash = path.indexOf('/', 1);
        String host = slash < 0 ? path.substring(1) : path.substring(1, slash);
        String target = slash < 0 ? "/" : path.substring(slash);
        String query = exchange.getQueryString();
        String url = "https://" + host + target + (query == null || query.isEmpty() ? "" : "?" + query);
        Map<String, String> headers = new LinkedHashMap<>();
        exchange.getRequestHeaders().forEach(values -> headers.put(values.getHeaderName().toString(),
                String.join(", ", values)));
        Page page;
        Request request = new Request(exchange.getRequestMethod().toString(), url, headers, System.nanoTime());
        synchronized (lock) {
            requests.add(request);
            int count = served.merge(url, 1, Integer::sum) - 1;
            List<Page> answers = pages.get(url);
            page = answers == null ? Page.status(404) : answers.get(Math.min(count, answers.size() - 1));
        }
        Consumer<Request> told = listener;
        if (told != null) {
            told.accept(request);
        }
        boolean unchanged = page.status() == 200 && notModified(request, page);
        exchange.setStatusCode(unchanged ? 304 : page.status());
        if (page.contentType() != null && !unchanged) {
            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, page.contentType());
        }
        page.headers().forEach((name, value) -> exchange.getResponseHeaders().put(HttpString.tryFromString(name),
                value));
        if (unchanged) {
            exchange.endExchange();
            return;
        }
        exchange.getResponseSender().send(ByteBuffer.wrap(page.body()));
    }

    // whether the request's condition says the client has the answer: If-None-Match first (RFC 9110 13.2.2)
    private static boolean notModified(Request request, Page page) {
        String match = request.header("If-None-Match");
        if (match != null) {
            return match.equals(header(page, "ETag"));
        }
        String since = request.header("If-Modified-Since");
        return since != null && since.equals(header(page, "Last-Modified"));
    }

    private static String header(Page page, String name) {
        return page.headers().entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }

    /**
     * A request the site got.
     *
     * @param method  the method
     * @param url     the URL, as the crawl requested it
     * @param headers the headers, each name with its values joined
     * @param nanos   when the site got it, as {@link System#nanoTime()}
     */
    public record Request(String method, String url, Map<String, String> headers, long nanos) {

        /**
         * The request as its method and URL.
         *
         * @return the line
         */
        public String line() {
            return method + " " + url;
        }

        /**
         * A header, whatever the case of its name.
         *
         * @param name the name
         * @return the value, or {@code null}
         */
        public String header(String name) {
            return headers.entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase(name))
                    .map(Map.Entry::getValue).findFirst().orElse(null);
        }
    }

    /**
     * An answer of the site.
     *
     * @param status      the status
     * @param contentType the content type, or {@code null} for none
     * @param body        the body
     * @param headers     more headers of the answer
     */
    public record Page(int status, String contentType, byte[] body, Map<String, String> headers) {

        /**
         * Copies the headers.
         *
         * @param status      the status
         * @param contentType the content type, or {@code null}
         * @param body        the body
         * @param headers     more headers
         */
        public Page {
            Objects.requireNonNull(body, "body");
            headers = Map.copyOf(headers);
        }

        /**
         * A body with a content type, answered 200.
         *
         * @param contentType the content type, or {@code null}
         * @param body        the body
         * @return the answer
         */
        public static Page of(String contentType, byte[] body) {
            return new Page(200, contentType, body, Map.of());
        }

        /**
         * An HTML page, answered 200.
         *
         * @param html the page
         * @return the answer
         */
        public static Page html(String html) {
            return of("text/html; charset=utf-8", html.getBytes(StandardCharsets.UTF_8));
        }

        /**
         * Plain text, answered 200, as a {@code robots.txt} or a list of URLs.
         *
         * @param text the text
         * @return the answer
         */
        public static Page text(String text) {
            return of("text/plain; charset=utf-8", text.getBytes(StandardCharsets.UTF_8));
        }

        /**
         * XML, answered 200, as a sitemap.
         *
         * @param xml the document
         * @return the answer
         */
        public static Page xml(String xml) {
            return of("application/xml", xml.getBytes(StandardCharsets.UTF_8));
        }

        /**
         * A file compressed with gzip, answered 200 as {@code application/gzip}, without a content coding: a
         * {@code sitemap.xml.gz}.
         *
         * @param content the content before it is compressed
         * @return the answer
         */
        public static Page gzip(String content) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (GZIPOutputStream gzip = new GZIPOutputStream(bytes)) {
                gzip.write(content.getBytes(StandardCharsets.UTF_8));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return of("application/gzip", bytes.toByteArray());
        }

        /**
         * A status with a short text.
         *
         * @param status the status
         * @return the answer
         */
        public static Page status(int status) {
            return new Page(status, "text/plain", ("status " + status).getBytes(StandardCharsets.UTF_8), Map.of());
        }

        /**
         * A redirect.
         *
         * @param status   the status: 301, 302, 303, 307 or 308
         * @param location the {@code Location}
         * @return the answer
         */
        public static Page redirect(int status, String location) {
            return new Page(status, null, new byte[0], Map.of("Location", location));
        }

        /**
         * The answer with one more header.
         *
         * @param name  the name
         * @param value the value
         * @return the answer
         */
        public Page with(String name, String value) {
            Map<String, String> more = new LinkedHashMap<>(headers);
            more.put(name, value);
            return new Page(status, contentType, body, more);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Page(int otherStatus, var otherType, var otherBody, var otherHeaders)
                    && status == otherStatus && Objects.equals(contentType, otherType)
                    && Arrays.equals(body, otherBody) && headers.equals(otherHeaders);
        }

        @Override
        public int hashCode() {
            return Objects.hash(status, contentType, Arrays.hashCode(body), headers);
        }

        @Override
        public String toString() {
            return "Page[status=" + status + ", contentType=" + contentType + ", body=" + body.length + " bytes]";
        }
    }
}
