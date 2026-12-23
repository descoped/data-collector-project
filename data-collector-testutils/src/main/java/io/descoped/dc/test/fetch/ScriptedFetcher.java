package io.descoped.dc.test.fetch;

import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchFailedException;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.fetch.SecretInput;
import io.descoped.dc.api.fetch.Session;
import io.descoped.dc.api.fetch.SessionRedirect;
import io.descoped.dc.api.fetch.SessionRequest;
import io.descoped.dc.api.fetch.SessionWait;
import io.descoped.dc.api.function.ArgumentType;
import io.descoped.dc.api.model.FeatureVersion;
import io.descoped.dc.testkit.simulator.OAuthIssuer;

import java.io.IOException;
import java.net.HttpCookie;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;

/**
 * A test fetcher, {@code scripted 1}, whose options say how it answers each request: with a status or none, a body in
 * memory or as a file, after a delay, after failing its first calls with an {@link IOException}. It writes what it is
 * given and what it does in a {@link Journal}, which a test names in the worker's configuration
 * ({@value #JOURNAL_KEY}) and reads after the run. It is registered where a test wants it, as {@link FilesFetcher} is.
 * <pre>
 * uses api 1, jq 1, scripted 1
 * get page "https://site.example/items" {
 *   fetch with scripted(status = '429, 200', retryAfter = 1, body = '{"items": []}')
 *   ...
 * }
 * </pre>
 * The options, all optional:
 * <ul>
 *     <li>{@code status}: the status of each call of a URL, in order, the last for every later call, as
 *     {@code '429, 200'}; without it the answer has no status;</li>
 *     <li>{@code retryAfter}: the seconds of a {@code Retry-After} header on a {@code 429} or a {@code 503};</li>
 *     <li>{@code body}: the body, {@code {}} without it; {@code contentType}: its type, {@code application/json}
 *     without it;</li>
 *     <li>{@code file}: {@code true} gives the body as a file, in {@code folder} when it is given;</li>
 *     <li>{@code delay}: the milliseconds it waits before it answers; with {@code stubborn = true} it waits them out
 *     even when its thread is interrupted, and answers after;</li>
 *     <li>{@code failures}: how many of the first calls of a URL throw an {@link IOException}, a
 *     {@link FetchFailedException} with the call's number as its reason;</li>
 *     <li>{@code location}: a URL that every other URL is redirected to, a {@code 302} with it as the
 *     {@code Location}: the fetcher follows no redirect, dc does;</li>
 *     <li>{@code endsAt}: the URL every other URL's fetch says it ended at, as a fetcher whose source moved it there
 *     without a redirect it gives;</li>
 *     <li>{@code asks}: a URL the fetcher asks dc about ({@link FetcherContext#mayReach}) before it answers, as one
 *     that makes requests of its own does; the journal keeps what dc said ({@link Journal#reached()});</li>
 *     <li>{@code etag}: the {@code ETag} of the answer, as a fetcher gives the validators of its source's document;</li>
 *     <li>{@code tooLarge}: {@code true} throws a {@link BodyTooLargeException}, as a fetcher that stops reading at
 *     the most of a body;</li>
 *     <li>{@code breaks}: a message that every call fails with as another library's exception does, an
 *     {@link IOException} of a fetch, an {@link IllegalStateException} of a session's page.</li>
 * </ul>
 * With {@value #FAIL_OPEN_KEY} {@code true} in the configuration, its provider fails to open it.
 * <p>
 * It opens browser sessions for a journey too, which run no browser: the opening waits {@code delay}, stubbornly with
 * {@code stubborn = true}, a step in the browser does nothing, a wait matches at once, the page is {@code body} of
 * {@code contentType} ({@code text/html} without it), as a file with {@code file = true}, and the session holds no
 * cookie; with {@code cookiesFail = true} reading its cookies fails; a redirect it is asked to catch is caught at once:
 * the redirect of the journal's issuer ({@link Journal#issuer(OAuthIssuer)}, {@link OAuthIssuer#authorize}) when the
 * session opened at its authorization endpoint, and only when it is the request's, or else one with the code
 * {@code scripted-code}. The journal counts the
 * sessions opened and closed.
 */
public final class ScriptedFetcher implements FetcherProvider {

    /**
     * The name of the fetcher.
     */
    public static final String NAME = "scripted";

    /**
     * The key of the configuration that names the journal of a run.
     */
    public static final String JOURNAL_KEY = "scripted.journal";

    /**
     * The key of the configuration that, {@code true}, makes the provider fail to open the fetcher.
     */
    public static final String FAIL_OPEN_KEY = "scripted.fail-open";

    private static final Map<String, Journal> JOURNALS = new ConcurrentHashMap<>();

    /**
     * Creates the provider, as the service loader does.
     */
    public ScriptedFetcher() {
        // the fetcher holds nothing until it is opened
    }

    /**
     * The journal of a name, made the first time it is asked for.
     *
     * @param name the name, as the configuration gives it under {@value #JOURNAL_KEY}
     * @return the journal
     */
    public static Journal journal(String name) {
        return JOURNALS.computeIfAbsent(name, _ -> new Journal());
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
        return "Answers each request as its options say, for the tests of dc's fetchers.";
    }

    @Override
    public List<FetcherOption> options() {
        return List.of(
                new FetcherOption("status", ArgumentType.TEXT, "the status of each call of a URL, in order", false),
                new FetcherOption("retryAfter", ArgumentType.WHOLE_NUMBER, "the seconds of a Retry-After", false),
                new FetcherOption("body", ArgumentType.TEXT, "the body", false),
                new FetcherOption("contentType", ArgumentType.TEXT, "the type of the body", false),
                new FetcherOption("file", ArgumentType.BOOLEAN, "whether the body is given as a file", false),
                new FetcherOption("folder", ArgumentType.TEXT, "the folder of the files", false),
                new FetcherOption("delay", ArgumentType.WHOLE_NUMBER, "the milliseconds before the answer", false),
                new FetcherOption("stubborn", ArgumentType.BOOLEAN, "whether the delay outlasts an interrupt", false),
                new FetcherOption("failures", ArgumentType.WHOLE_NUMBER, "how many first calls fail", false),
                new FetcherOption("location", ArgumentType.TEXT, "the URL every other URL is redirected to", false),
                new FetcherOption("endsAt", ArgumentType.TEXT, "the URL every other URL's fetch ends at", false),
                new FetcherOption("asks", ArgumentType.TEXT, "a URL it asks dc whether it may reach", false),
                new FetcherOption("etag", ArgumentType.TEXT, "the ETag of the answer", false),
                new FetcherOption("tooLarge", ArgumentType.BOOLEAN, "whether the body is over the most", false),
                new FetcherOption("breaks", ArgumentType.TEXT, "the message every call fails with", false),
                new FetcherOption("cookiesFail", ArgumentType.BOOLEAN, "whether a session fails to read its cookies",
                        false));
    }

    @Override
    public boolean sessions() {
        return true;
    }

    @Override
    public Fetcher open(FetcherContext context) {
        Journal journal = journal(context.configuration(JOURNAL_KEY).orElse("default"));
        journal.opens.incrementAndGet();
        if (context.configuration(FAIL_OPEN_KEY).map(Boolean::parseBoolean).orElse(false)) {
            throw new IllegalStateException("the scripted fetcher is told not to open");
        }
        return new Scripted(journal, context);
    }

    /**
     * What the fetchers of a run were given and did.
     */
    public static final class Journal {

        private final AtomicInteger opens = new AtomicInteger();
        private final AtomicInteger closes = new AtomicInteger();
        private final AtomicInteger sessions = new AtomicInteger();
        private final AtomicInteger sessionCloses = new AtomicInteger();
        private final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
        private final List<Path> files = Collections.synchronizedList(new ArrayList<>());
        private final List<Boolean> reached = Collections.synchronizedList(new ArrayList<>());
        private volatile OAuthIssuer issuer;

        private Journal() {
        }

        /**
         * The issuer whose person approves at once in a session that opens at its authorization endpoint.
         *
         * @param approving the issuer
         * @return this journal
         */
        public Journal issuer(OAuthIssuer approving) {
            this.issuer = approving;
            return this;
        }

        /**
         * How many times a provider was asked to open the fetcher, also when it failed to.
         *
         * @return the count
         */
        public int opens() {
            return opens.get();
        }

        /**
         * How many times the fetcher was closed.
         *
         * @return the count
         */
        public int closes() {
            return closes.get();
        }

        /**
         * How many browser sessions the fetcher opened, counted when the opening ends.
         *
         * @return the count
         */
        public int sessions() {
            return sessions.get();
        }

        /**
         * How many browser sessions were closed.
         *
         * @return the count
         */
        public int sessionCloses() {
            return sessionCloses.get();
        }

        /**
         * Each call of the fetcher, in the order they came.
         *
         * @return a copy of the calls
         */
        public List<Call> calls() {
            synchronized (calls) {
                return List.copyOf(calls);
            }
        }

        /**
         * What dc said of each URL the fetcher asked it about ({@code asks}), in the order it asked.
         *
         * @return a copy of the answers
         */
        public List<Boolean> reached() {
            synchronized (reached) {
                return List.copyOf(reached);
            }
        }

        /**
         * Each file the fetcher gave, or made before it was interrupted.
         *
         * @return a copy of the paths
         */
        public List<Path> files() {
            synchronized (files) {
                return List.copyOf(files);
            }
        }
    }

    /**
     * One call of the fetcher.
     *
     * @param url     the URL
     * @param headers the headers it was given
     * @param attempt the attempt, as dc counts it
     * @param nanos   when it came, by {@link System#nanoTime()}
     */
    public record Call(String url, Map<String, List<String>> headers, int attempt, long nanos) {
    }

    // a session that runs no browser: its steps do nothing, its waits match, its page is the body of the options
    private static final class ScriptedSession implements Session {

        private final Journal journal;
        private final URI url;
        private final Map<String, Object> options;
        private final SessionRedirect redirect;
        private boolean closed;

        ScriptedSession(Journal journal, URI url, Map<String, Object> options, SessionRedirect redirect) {
            this.journal = journal;
            this.url = url;
            this.options = options;
            this.redirect = redirect;
        }

        @Override
        public void go(URI to) {
            // nothing to open
        }

        @Override
        public void type(String selector, SecretInput secret) throws IOException {
            throw new FetchFailedException("The scripted session types nothing");
        }

        @Override
        public void click(String selector) {
            // nothing to click
        }

        @Override
        public void select(String selector, String value) {
            // nothing to choose
        }

        @Override
        public boolean waitFor(SessionWait until, Duration upTo) {
            return true;
        }

        // the person approves at once: at the journal's issuer's authorization endpoint, its redirect, caught only
        // when it is the request's, as a browser's pattern would; elsewhere a redirect with the code scripted-code
        @Override
        public Optional<URI> waitForRedirect(Duration upTo) throws IOException {
            if (redirect == null) {
                throw new FetchFailedException("The session catches no redirect");
            }
            OAuthIssuer issuer = journal.issuer;
            if (issuer != null && url.toString().startsWith(issuer.authorizationEndpoint())) {
                return issuer.authorize(url).map(URI::create).filter(redirect::isIt);
            }
            String uri = redirect.uri().toString();
            return Optional.of(URI.create(uri + (redirect.uri().getRawQuery() == null ? "?" : "&")
                    + "code=scripted-code&state=" + redirect.state()));
        }

        @Override
        public Fetched page() throws IOException {
            if (options.get("breaks") instanceof String message) {
                throw new IllegalStateException(message);
            }
            byte[] body = (options.get("body") instanceof String text ? text : "<html><body></body></html>")
                    .getBytes(StandardCharsets.UTF_8);
            String contentType = options.get("contentType") instanceof String type ? type : "text/html";
            Map<String, List<String>> headers = Map.of("Content-Type", List.of(contentType));
            if (!Boolean.TRUE.equals(options.get("file"))) {
                return Fetched.bytes(url, OptionalInt.empty(), headers, contentType, body, Map.of());
            }
            FileAttribute<?> ownerOnly = PosixFilePermissions.asFileAttribute(
                    PosixFilePermissions.fromString("rw-------"));
            Path file = options.get("folder") instanceof String folder
                    ? Files.createTempFile(Path.of(folder), "scripted-", ".page", ownerOnly)
                    : Files.createTempFile("scripted-", ".page", ownerOnly);
            Files.write(file, body);
            journal.files.add(file);
            return Fetched.file(url, OptionalInt.empty(), headers, contentType, file, Map.of());
        }

        @Override
        public List<HttpCookie> cookies(List<URI> origins) throws IOException {
            if (Boolean.TRUE.equals(options.get("cookiesFail"))) {
                throw new FetchFailedException("The scripted session fails to read its cookies");
            }
            return List.of();
        }

        @Override
        public synchronized void close() {
            if (!closed) {
                closed = true;
                journal.sessionCloses.incrementAndGet();
            }
        }
    }

    // the fetcher of a run: each URL has its count of calls, which picks the status and the failures
    private static final class Scripted implements Fetcher {

        private final Journal journal;
        private final Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();

        private final FetcherContext context;

        Scripted(Journal journal, FetcherContext context) {
            this.journal = journal;
            this.context = context;
        }

        @Override
        public Fetched fetch(FetchRequest request) throws IOException, InterruptedException {
            String url = request.url().toString();
            journal.calls.add(new Call(url, request.headers(), request.attempt(), System.nanoTime()));
            int call = counts.computeIfAbsent(url, _ -> new AtomicInteger()).getAndIncrement();
            Map<String, Object> options = request.options();
            if (options.get("asks") instanceof String asked) {
                journal.reached.add(context.mayReach(URI.create(asked)));
            }
            if (options.get("breaks") instanceof String message) {
                throw new IOException(message);
            }
            if (call < whole(options.get("failures"), 0)) {
                throw new FetchFailedException("The scripted fetcher fails call " + (call + 1));
            }
            if (Boolean.TRUE.equals(options.get("tooLarge"))) {
                throw new BodyTooLargeException("The scripted body exceeds the maximum body size");
            }
            byte[] body = (options.get("body") instanceof String text ? text : "{}")
                    .getBytes(StandardCharsets.UTF_8);
            if (body.length > context.maxBodyBytes()) {
                throw new BodyTooLargeException("The scripted body exceeds the maximum body size");
            }
            String contentType = options.get("contentType") instanceof String type ? type : "application/json";
            Path file = null;
            if (Boolean.TRUE.equals(options.get("file"))) {
                // readable and writable by its owner alone, also in the shared temporary folder
                FileAttribute<?> ownerOnly = PosixFilePermissions.asFileAttribute(
                        PosixFilePermissions.fromString("rw-------"));
                file = options.get("folder") instanceof String folder
                        ? Files.createTempFile(Path.of(folder), "scripted-", ".body", ownerOnly)
                        : Files.createTempFile("scripted-", ".body", ownerOnly);
                Files.write(file, body);
                journal.files.add(file);
            }
            pause(whole(options.get("delay"), 0), Boolean.TRUE.equals(options.get("stubborn")));
            OptionalInt status = status(options.get("status"), call);
            Map<String, List<String>> headers = new LinkedHashMap<>();
            headers.put("Content-Type", List.of(contentType));
            if (options.get("etag") instanceof String etag) {
                headers.put("ETag", List.of(etag));
            }
            if (options.get("location") instanceof String location && !location.equals(url)) {
                status = OptionalInt.of(302);
                headers.put("Location", List.of(location));
            }
            int retryAfter = whole(options.get("retryAfter"), -1);
            if (retryAfter >= 0 && status.isPresent() && (status.getAsInt() == 429 || status.getAsInt() == 503)) {
                headers.put("Retry-After", List.of(String.valueOf(retryAfter)));
            }
            Map<String, String> details = Map.of("call", String.valueOf(call + 1));
            URI ended = options.get("endsAt") instanceof String at && !at.equals(url) ? URI.create(at)
                    : request.url();
            return file == null
                    ? Fetched.bytes(ended, status, headers, contentType, body, details)
                    : Fetched.file(ended, status, headers, contentType, file, details);
        }

        @Override
        public Session session(SessionRequest request) throws IOException, InterruptedException {
            Map<String, Object> options = request.options();
            pause(whole(options.get("delay"), 0), Boolean.TRUE.equals(options.get("stubborn")));
            journal.sessions.incrementAndGet();
            return new ScriptedSession(journal, request.url(), options, request.redirect().orElse(null));
        }

        @Override
        public void close() {
            journal.closes.incrementAndGet();
        }

        // the delay; a stubborn one is waited out, and the interrupt it outlasted is kept
        private static void pause(int millis, boolean stubborn) throws InterruptedException {
            if (millis <= 0) {
                return;
            }
            if (!stubborn) {
                TimeUnit.MILLISECONDS.sleep(millis);
                return;
            }
            long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
            boolean interrupted = false;
            for (long left = end - System.nanoTime(); left > 0; left = end - System.nanoTime()) {
                // the interrupt is taken and kept, so that parking waits again instead of returning at once
                interrupted |= Thread.interrupted();
                LockSupport.parkNanos(left);
            }
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        // the status of a call: the one at its place in the list, or the last
        private static OptionalInt status(Object written, int call) {
            if (!(written instanceof String text) || text.isBlank()) {
                return OptionalInt.empty();
            }
            String[] statuses = text.split(",");
            return OptionalInt.of(Integer.parseInt(statuses[Math.min(call, statuses.length - 1)].strip()));
        }

        private static int whole(Object value, int otherwise) {
            return value instanceof Long number ? number.intValue() : otherwise;
        }
    }
}
