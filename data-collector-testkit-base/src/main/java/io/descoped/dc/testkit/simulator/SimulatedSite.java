package io.descoped.dc.testkit.simulator;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.zip.GZIPOutputStream;

/**
 * A web site a test lays out for a crawl: pages and files of any kind, {@code robots.txt} files, sitemaps (an index, a
 * {@code urlset}, a plain list, gzip), any status, redirects and stubs, on several hosts. It answers for the origins of
 * the URLs the test gives it ({@link #origins()}), so a case serves it with {@code SpecificationCase.serve} and the
 * crawl's requests reach it as they would reach the hosts:
 * <pre>{@code
 * SimulatedSite site = new SimulatedSite()
 *         .page("https://www.site.test/robots.txt", Page.text("User-agent: *\nAllow: /"))
 *         .page("https://www.site.test/", Page.html("<a href=\"/a\">a</a>"));
 * try (SpecificationCase crawl = SpecificationCase.open().serve(site)) {
 *     crawl.run(text).assertCompleted();
 *     assertEquals(List.of("GET https://www.site.test/robots.txt", ...), site.requests());
 * }
 * }</pre>
 * A URL is answered with the answers the test gave it, in order, and the last again once they are used: so a page can
 * be a stub once and then itself. A URL the test gave nothing answers {@code 404}. An answer {@code 200} with an
 * {@code ETag} or a {@code Last-Modified} ({@link Page#with}) is answered {@code 304}, with its headers and no body, to
 * a request whose {@code If-None-Match} is that {@code ETag}, or, without an {@code If-None-Match}, whose
 * {@code If-Modified-Since} is that {@code Last-Modified} (RFC 9110 13.2). The site keeps every request it got, in
 * order, as its method and its URL ({@link #requests()}), and the headers of each, and tells a listener of each request
 * before it answers it ({@link #onRequest}).
 * <p>
 * A request whose host does not tell its origin ({@link SourceExchange#origin()}) names the site's host in the first
 * element of its path, {@code /www.site.test/a} for {@code https://www.site.test/a}.
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
public final class SimulatedSite implements SimulatedSource {

    private final Map<String, List<Page>> pages = new ConcurrentHashMap<>();
    private final Map<String, Integer> served = new LinkedHashMap<>();
    private final List<Request> requests = new ArrayList<>();
    private final Object lock = new Object();
    private volatile Consumer<Request> listener;

    /**
     * Creates a site with no page: it answers every URL {@code 404}.
     */
    public SimulatedSite() {
        // the test lays the site out
    }

    /**
     * Forgets the pages, the requests and the listener.
     */
    public void reset() {
        listener = null;
        pages.clear();
        forgetRequests();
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
     * @throws IllegalArgumentException when there is no answer, or the URL is not absolute
     */
    public SimulatedSite page(String url, Page... answers) {
        if (answers.length == 0) {
            throw new IllegalArgumentException("A URL has at least one response");
        }
        originOf(url);
        pages.put(url, List.of(answers));
        return this;
    }

    /**
     * Tells a listener of each request the site gets, after it is kept and before it is answered: a test can stop a
     * run at a request of its choice. It runs on the thread that serves the request, and what it throws ends that
     * request without an answer. {@link #reset()} forgets it.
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
     * The origins of the URLs the test gave the site, in the order they were first given.
     *
     * @return the origins, such as {@code https://www.site.test}
     */
    @Override
    public List<String> origins() {
        Set<String> origins = new LinkedHashSet<>();
        pages.keySet().stream().sorted().forEach(url -> origins.add(originOf(url)));
        return List.copyOf(origins);
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        String target = exchange.target();
        String origin = exchange.origin();
        if (origin == null) {
            // the host in the first element of the path
            int slash = target.indexOf('/', 1);
            int question = target.indexOf('?');
            int end = slash < 0 ? (question < 0 ? target.length() : question) : slash;
            origin = "https://" + target.substring(1, end);
            target = target.substring(end);
            if (target.isEmpty() || target.startsWith("?")) {
                target = "/" + target;
            }
        }
        String url = origin + target;
        Map<String, String> headers = new LinkedHashMap<>();
        exchange.headers().forEach((name, values) -> headers.put(name, String.join(", ", values)));
        Request request = new Request(exchange.method(), url, headers, System.nanoTime());
        Page page;
        synchronized (lock) {
            requests.add(request);
            int count = served.merge(url, 1, Integer::sum) - 1;
            List<Page> answers = pages.get(url);
            page = answers == null ? Page.status(404) : answers.get(Math.min(count, answers.size() - 1));
        }
        Consumer<Request> told = listener;
        if (told != null) {
            try {
                told.accept(request);
            } catch (RuntimeException e) {
                exchange.abort();
                throw e;
            }
        }
        boolean unchanged = page.status() == 200 && notModified(request, page);
        Map<String, List<String>> answer = new LinkedHashMap<>();
        if (page.contentType() != null && !unchanged) {
            answer.put("Content-Type", List.of(page.contentType()));
        }
        page.headers().forEach((name, value) -> answer.put(name, List.of(value)));
        exchange.answer(unchanged ? 304 : page.status(), answer, unchanged ? new byte[0] : page.body());
    }

    // the origin of an absolute URL: its scheme, host and port, lower case
    private static String originOf(String url) {
        URI uri = URI.create(Objects.requireNonNull(url, "url"));
        if (!uri.isAbsolute() || uri.getHost() == null) {
            throw new IllegalArgumentException("Not an absolute URL: " + url);
        }
        return uri.getScheme().toLowerCase(Locale.ROOT) + "://" + uri.getHost().toLowerCase(Locale.ROOT)
                + (uri.getPort() < 0 ? "" : ":" + uri.getPort());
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
         * Copies the headers.
         *
         * @param method  the method
         * @param url     the URL
         * @param headers the headers
         * @param nanos   when the site got it
         */
        public Request {
            headers = Map.copyOf(headers);
        }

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
            headers = Collections.unmodifiableMap(new LinkedHashMap<>(headers));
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
