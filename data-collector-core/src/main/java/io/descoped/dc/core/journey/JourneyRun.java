package io.descoped.dc.core.journey;

import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.Session;
import io.descoped.dc.api.fetch.SessionRequest;
import io.descoped.dc.api.fetch.SessionWait;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Query;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.LanguageQuery;
import io.descoped.dc.api.model.auth.JourneyLogin;
import io.descoped.dc.api.model.auth.OAuthLogin;
import io.descoped.dc.api.model.journey.Click;
import io.descoped.dc.api.model.journey.GoTo;
import io.descoped.dc.api.model.journey.InBrowser;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.BrowserStep;
import io.descoped.dc.api.model.journey.SelectOption;
import io.descoped.dc.api.model.journey.TypeSecret;
import io.descoped.dc.api.model.journey.WaitFor;
import io.descoped.dc.api.plan.Origin;
import io.descoped.dc.core.auth.Logins;
import io.descoped.dc.core.credential.CredentialStore;
import io.descoped.dc.core.credential.TypedSecret;
import io.descoped.dc.core.document.DocumentKind;
import io.descoped.dc.core.document.ResponseRefusedException;
import io.descoped.dc.core.engine.Doc;
import io.descoped.dc.core.engine.Fetched;
import io.descoped.dc.core.engine.FetchedResponse;
import io.descoped.dc.core.engine.Origins;
import io.descoped.dc.core.engine.PlugInFailure;
import io.descoped.dc.core.engine.RequestSender;
import io.descoped.dc.core.engine.RunControl;
import io.descoped.dc.core.engine.RunFetchers;
import io.descoped.dc.core.engine.Settings;
import io.descoped.dc.core.engine.StartRun;
import io.descoped.dc.core.http.Headers;
import io.descoped.dc.core.util.ConfigurationMap;
import io.descoped.dc.core.value.Values;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.HttpCookie;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * The run of a journey, the start of its specification: a browser session of its fetcher, opened at its URL, its steps
 * in the browser one at a time, in order, then the page the browser ends on, which the journey's steps on the page
 * read as a function's response ({@code Functions}), and the cookies of each login from it ({@link Logins}).
 * <p>
 * Before the run sends anything ({@link #of}), each URL the journey opens (its own, each {@code go to}) and waits for
 * ({@code wait for url}) is filled in from the specification's parameters, the source's URL before one that starts
 * with {@code /}, and its origin must be one the operator allows ({@value #ALLOWED_ORIGINS}, which lists the identity
 * providers too): one that is not, or a list that is not set, refuses the run ({@value #ORIGIN_NOT_ALLOWED}). A run
 * whose journey gives a login its session, or types a secret, stores to a topic that is encrypted: without
 * {@code data.collector.content.rawdata.encryption.keys} it is refused ({@value #NOT_ENCRYPTED}).
 * <p>
 * Every step runs on one thread of the journey's own, the same for each, under dc's deadline: the opening under twice
 * the time of an attempt ({@code data.collector.http.request-timeout}: it takes a browser and opens the first
 * page), a {@code wait for} under its bound and the time of an attempt (its last look takes a step's time), and the
 * others under the time of an attempt. A {@code type} reads its secret on that thread into guarded memory
 * ({@link CredentialStore#typing}), gives it to the session, which types it only into a page and a field of an origin
 * the operator binds it to, and wipes it when the step ends, however it ends. A step past its deadline is interrupted,
 * and the run fails with
 * {@value #TIMEOUT}; so does a {@code wait for} the page never matched within its bound. A step that fails fails the
 * run. A login from the journey that the browser holds no cookie for, of its origins, fails the run when the steps
 * end ({@value #NO_SESSION}), before anything reads the source.
 * <p>
 * The session is closed when the page and the cookies have been read, or the journey failed, however it ended: the
 * steps on the page need no browser. A step past its deadline may still be inside the session then: the journey's
 * thread is given a while to end ({@link #LAST_WAIT}), and the session is closed after it, ended or not. A session
 * that opens after its opening was given up is closed as it comes, and so is the file of a page that is not read.
 * Nothing of a session is logged; a failure names the step by its number and kind, never a URL, a selector or a
 * value.
 */
public final class JourneyRun implements StartRun {

    /**
     * The operator's list of the origins a journey's browser may open: the sites and their identity providers.
     */
    static final String ALLOWED_ORIGINS = "data.collector.journey.allowed-origins";

    /**
     * The code of a step that did not end within its deadline, or a wait the page did not match within its bound.
     */
    static final String TIMEOUT = "journey.timeout";

    /**
     * The code of a URL of a journey whose origin the operator does not allow.
     */
    static final String ORIGIN_NOT_ALLOWED = "journey.origin-not-allowed";

    /**
     * The code of a journey that gives a login its session, or types a secret, to a topic that is not encrypted.
     */
    static final String NOT_ENCRYPTED = "journey.not-encrypted";

    /**
     * The code of a journey that ends its steps in the browser and leaves a login from it no cookie for its origins.
     */
    static final String NO_SESSION = "journey.no-session";

    /**
     * How long the end of a journey waits for its thread to end before it closes the session.
     */
    static final Duration LAST_WAIT = Duration.ofSeconds(1);

    private static final String ENCRYPTION_KEYS = "data.collector.content.rawdata.encryption.keys";
    private static final String TEXT_HTML = "text/html";

    private final Journey journey;
    private final InBrowser browser;
    private final URI url;
    private final List<Step> steps;
    private final Settings settings;
    private final RunFetchers fetchers;
    private final Logins logins;
    private final Origins origins;
    private final Values values;
    private final Map<String, Object> parameters;
    private final CredentialStore credentials;
    private final RunControl control;
    private final Set<Origin> allowed;
    private final Consumer<String> reach;

    // a step in the browser, filled in: what it does, and its deadline
    private record Step(String kind, BrowserStep step, URI url, String selector, String value, SessionWait until,
                        Duration upTo, String secret) {
        @Override
        public String toString() {
            return "Step[" + kind + "]";
        }
    }

    private JourneyRun(Journey journey, InBrowser browser, URI url, List<Step> steps, Settings settings,
                       RunFetchers fetchers, Logins logins, Origins origins, Values values,
                       Map<String, Object> parameters, CredentialStore credentials, RunControl control,
                       Set<Origin> allowed, Consumer<String> reach) {
        this.journey = journey;
        this.browser = browser;
        this.url = url;
        this.steps = steps;
        this.settings = settings;
        this.fetchers = fetchers;
        this.logins = logins;
        this.origins = origins;
        this.values = values;
        this.parameters = parameters;
        this.credentials = credentials;
        this.control = control;
        this.allowed = allowed;
        this.reach = reach;
    }

    /**
     * The run of a journey, filled in and checked before the run sends anything.
     *
     * @param model         the specification, whose start the journey is
     * @param journey       the journey
     * @param source        the source's URL, filled in, or {@code null} when it has none
     * @param configuration the configuration: the origins the operator allows, and the encryption of the topic
     * @param values        what fills the values
     * @param parameters    the values of the specification's parameters
     * @param settings      the run's settings
     * @param fetchers      the run's fetchers
     * @param logins        the run's logins
     * @param origins       where the run's credentials may go
     * @param credentials   the worker's credentials
     * @param control       the run's control
     * @param reach         refuses a URL the journey may not open, by its name alone
     * @return the run
     * @throws RunFailedException when a URL cannot be filled in, is not one, or is of an origin the operator does not
     *                            allow, or the topic is not encrypted and must be
     * @throws io.descoped.dc.core.http.AddressGuard.AddressRefusedException when a URL is one dc does not reach by its
     *                            name or address, or the application's destination check refuses it
     */
    public static JourneyRun of(Specification model, Journey journey, String source, ConfigurationMap configuration,
                                Values values, Map<String, Object> parameters, Settings settings, RunFetchers fetchers,
                                Logins logins, Origins origins, CredentialStore credentials, RunControl control,
                                Consumer<String> reach) {
        if (!(journey.walk() instanceof InBrowser browser)) {
            throw new IllegalArgumentException("The journey " + journey.id() + " walks by requests, not in a"
                    + " browser");
        }
        requireEncrypted(model, journey, browser, configuration);
        Set<Origin> allowed = allowed(configuration);
        // a journey a login of the authorization code grant goes through opens where the issuer says, at the run
        URI start = browser.url() == null ? null : url(journey, browser.url(), source, values, parameters, "url",
                "its URL", allowed);
        List<Step> steps = new ArrayList<>();
        Duration step = settings.requestTimeout();
        for (int i = 0; i < browser.steps().size(); i++) {
            BrowserStep written = browser.steps().get(i);
            String field = "browserSteps[" + i + "]";
            String what = "the step " + (i + 1);
            steps.add(switch (written) {
                case GoTo(var to) -> new Step("go to", written, url(journey, to, source, values, parameters, field,
                        what, allowed), null, null, null, step, null);
                case Click(var target) -> new Step("click", written, null, selector(target), null, null, step, null);
                case SelectOption(var target, var option) -> new Step("select", written, null, selector(target),
                        values.fillPublic(option, parameters, field + ".option"), null, step, null);
                case TypeSecret(var target, var secret) -> new Step("type", written, null, selector(target), null,
                        null, step, secret.name());
                case WaitFor(var until, var upTo) -> new Step("wait for", written, null, null, null, switch (until) {
                    case WaitFor.Url(var prefix) -> new SessionWait.Url(url(journey, prefix, source, values,
                            parameters, field + ".until", what, allowed));
                    case WaitFor.Text(var text) -> new SessionWait.Text(values.fillPublic(text, parameters,
                            field + ".until"));
                    case WaitFor.Element(var selector) -> new SessionWait.Element(selector(selector));
                    // the redirect of the login through the journey, which its session is asked to catch
                    case WaitFor.Redirect _ -> null;
                }, upTo.plus(step), null);
            });
        }
        // what the browser is told to open, before it is: the fetcher asks dc about it too
        if (start != null) {
            reach.accept(start.toString());
        }
        steps.stream().filter(each -> each.url() != null).forEach(each -> reach.accept(each.url().toString()));
        return new JourneyRun(journey, browser, start, List.copyOf(steps), settings, fetchers, logins, origins, values,
                parameters, credentials, control, allowed, reach);
    }

    /**
     * Whether this is the run of a journey.
     *
     * @param function the journey
     * @return {@code true} when it is this run's
     */
    @Override
    public boolean isOf(Function function) {
        return journey.equals(function);
    }

    /**
     * Runs the journey's steps in the browser, then reads the page it ends on and gives each login from it its
     * session; the session is closed, however the steps end. A journey a login of the authorization code grant goes
     * through opens at the issuer's authorization endpoint, which the login's pushed request names, and its last step
     * waits for the issuer's redirect, which the session catches before it leaves the browser; then the login
     * exchanges the code, and the journey has no page.
     *
     * @param sender what sends the requests of a login through the journey
     * @return the page, as a function's response
     * @throws RunFailedException when a step fails, or does not end within its deadline
     * @throws io.descoped.dc.core.executor.TerminationException when the run was stopped
     */
    @Override
    public Fetched run(RequestSender sender) {
        control.check();
        long started = System.nanoTime();
        Fetcher fetcher = fetchers.fetcher(browser.fetch().fetcher());
        String through = logins.throughJourney(journey.id());
        // the issuer's authorization endpoint is checked before the login's request is pushed to it
        Logins.Authorization authorization = null;
        if (through != null) {
            authorization = logins.authorize(through, sender, endpoint -> {
                Origin origin = Origin.of(endpoint.toString());
                if (origin == null || !allowed.contains(origin)) {
                    throw new RunFailedException(ORIGIN_NOT_ALLOWED + ": The journey " + journey.id() + " opens"
                            + " the authorization endpoint of the issuer of the login '" + through + "', whose"
                            + " origin the operator does not allow: " + ALLOWED_ORIGINS + (allowed.isEmpty()
                            ? " is not set" : " does not list it"));
                }
                reach.accept(endpoint.toString());
            });
        }
        URI opens = authorization == null ? url : authorization.url();
        Map<String, Object> options = options(opens);
        ExecutorService thread = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("dc-journey-"
                + journey.id()).factory());
        Held held = new Held();
        try {
            SessionRequest request = new SessionRequest(opens, options, authorization == null ? null
                    : authorization.redirect());
            Session opened = call(thread, () -> {
                Session made = fetcher.session(request);
                if (made == null) {
                    throw new RunFailedException("The fetcher " + browser.fetch().fetcher() + " returned no session");
                }
                held.session(made);
                return made;
            }, settings.requestTimeout().multipliedBy(2), "the opening of its session");
            URI caught = null;
            for (int i = 0; i < steps.size(); i++) {
                control.check();
                URI redirect = step(thread, opened, i, steps.get(i));
                caught = redirect == null ? caught : redirect;
            }
            control.check();
            if (authorization != null) {
                // the browser is done with: the code goes to the token endpoint from dc, and there is no page
                end(thread, held);
                logins.authorized(through, caught, sender);
                return fetched(authorization.redirect().uri(), System.nanoTime() - started);
            }
            io.descoped.dc.api.fetch.Fetched page = call(thread, () -> held.page(opened.page()),
                    settings.requestTimeout(), "the reading of its page");
            for (String login : logins.fromJourney(journey.id())) {
                List<URI> to = origins.ofLogin(login);
                List<HttpCookie> cookies = call(thread, () -> opened.cookies(to), settings.requestTimeout(),
                        "the reading of its cookies");
                if (!logins.journeyEnded(login, cookies, to)) {
                    throw new RunFailedException(NO_SESSION + ": The journey " + journey.id() + " ended its steps in"
                            + " the browser, and left the login '" + login + "' no cookie for its origins: the person"
                            + " may not have logged in, or the steps end before the login does");
                }
            }
            return fetched(page, System.nanoTime() - started);
        } finally {
            end(thread, held);
        }
    }

    // the end of a journey, however it ends: its thread is interrupted and given a while to end, as a step past its
    // deadline may still be inside the session; then the session is closed, also one that opens later, and the file
    // of a page that was not read is deleted; a stop of the run waits for it
    private static void end(ExecutorService thread, Held held) {
        boolean interrupted = Thread.interrupted();
        try {
            thread.shutdownNow();
            try {
                thread.awaitTermination(LAST_WAIT.toNanos(), TimeUnit.NANOSECONDS);
            } catch (InterruptedException _) {
                interrupted = true;
            }
            held.end();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // what the journey's thread opened, which the end of the journey closes and deletes, whenever it came: a
    // session, and the file of a page; one that comes after the end is closed or deleted at once
    private static final class Held {

        private Session session;
        private final List<Path> files = new ArrayList<>();
        private boolean ended;

        void session(Session opened) throws InterruptedException {
            synchronized (this) {
                if (!ended) {
                    session = opened;
                    return;
                }
            }
            close(opened);
            throw new InterruptedException("The journey ended before its session opened");
        }

        io.descoped.dc.api.fetch.Fetched page(io.descoped.dc.api.fetch.Fetched page) {
            Path file = page.file().orElse(null);
            if (file == null) {
                return page;
            }
            synchronized (this) {
                if (!ended) {
                    files.add(file);
                    return page;
                }
            }
            delete(file);
            return page;
        }

        void end() {
            Session last;
            List<Path> left;
            synchronized (this) {
                ended = true;
                last = session;
                session = null;
                left = List.copyOf(files);
                files.clear();
            }
            try {
                close(last);
            } finally {
                left.forEach(JourneyRun::delete);
            }
        }
    }

    // a file of the fetcher's that cannot be deleted holds a page of the run, and is the fetcher's
    private static void delete(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException _) {
            // left to the fetcher
        }
    }

    // the session is closed even when the run was stopped: the interrupt waits until the browser is told to end
    private static void close(Session session) {
        if (session == null) {
            return;
        }
        boolean interrupted = Thread.interrupted();
        try {
            session.close();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // the values of the fetcher's options; a secret one may go only to the origin of the URL the journey opens
    private Map<String, Object> options(URI opens) {
        Map<String, Object> options = new LinkedHashMap<>();
        Set<String> read = new LinkedHashSet<>();
        browser.fetch().options().forEach((name, option) -> options.put(name, values.argument(option, parameters,
                "the fetcher " + browser.fetch().fetcher(), read::add)));
        credentials.requireBound(read, opens.toString());
        return options;
    }

    // one step in the browser, on the journey's thread, under its deadline; the redirect a wait for redirect caught
    private URI step(ExecutorService thread, Session session, int index, Step step) {
        String what = "the step " + (index + 1) + " (" + step.kind() + ")";
        if (step.step() instanceof WaitFor(WaitFor.Redirect _, var upTo)) {
            return call(thread, () -> session.waitForRedirect(upTo), step.upTo(), what)
                    .orElseThrow(() -> new RunFailedException(TIMEOUT + ": The browser of the journey " + journey.id()
                            + " was not sent to the redirect of its login within the " + upTo + " of " + what
                            + ": the person may not have logged in"));
        }
        switch (step.step()) {
            case GoTo _ -> call(thread, () -> {
                session.go(step.url());
                return null;
            }, step.upTo(), what);
            case Click _ -> call(thread, () -> {
                session.click(step.selector());
                return null;
            }, step.upTo(), what);
            case SelectOption _ -> call(thread, () -> {
                session.select(step.selector(), step.value());
                return null;
            }, step.upTo(), what);
            // the secret is read on the journey's thread, given to the session in guarded memory, and wiped when the
            // step ends, however it ends
            case TypeSecret _ -> call(thread, () -> {
                try (TypedSecret secret = credentials.typing(step.secret())) {
                    session.type(step.selector(), secret);
                }
                return null;
            }, step.upTo(), what);
            case WaitFor(_, var upTo) -> {
                boolean matched = call(thread, () -> session.waitFor(step.until(), upTo), step.upTo(), what);
                if (!matched) {
                    throw new RunFailedException(TIMEOUT + ": The page of the journey " + journey.id() + " did not"
                            + " match " + what + " within its " + upTo);
                }
            }
        }
        return null;
    }

    // what a step does, on the journey's thread, waited for until its deadline: past it the step is interrupted, and
    // the journey fails; a stop of the run interrupts it too
    private <T> T call(ExecutorService thread, Callable<T> action, Duration deadline, String what) {
        Future<T> done = thread.submit(action);
        try {
            return done.get(deadline.toNanos(), TimeUnit.NANOSECONDS);
        } catch (InterruptedException e) {
            done.cancel(true);
            Thread.currentThread().interrupt();
            throw new RunFailedException(e);
        } catch (TimeoutException _) {
            done.cancel(true);
            throw new RunFailedException(TIMEOUT + ": " + capital(what) + " of the journey " + journey.id()
                    + " did not end within " + deadline);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof BodyTooLargeException) {
                throw ResponseRefusedException.tooLarge(settings.maxBodyBytes(), Settings.MAX_BODY_BYTES);
            }
            if (cause instanceof Error error) {
                throw error;
            }
            // what dc's own code throws goes on as it is; a plug-in's failure is told by its class and its reason,
            // never by its message, which may hold a typed value, a URL's query or a part of the page
            if (cause instanceof RuntimeException failure && PlugInFailure.dcs(failure)) {
                throw failure;
            }
            throw PlugInFailure.of(capital(what) + " of the journey " + journey.id(), RequestSender.failure(cause));
        }
    }

    private static String capital(String text) {
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    // no page: a journey that ends at the issuer's redirect, which its steps on the page do not read
    private Fetched fetched(URI redirect, long nanos) {
        byte[] body = new byte[0];
        Headers headers = new Headers(Map.of("Content-Type", List.of(TEXT_HTML)));
        String at = redirect.toString();
        FetchedResponse response = new FetchedResponse(at, headers, java.util.OptionalInt.empty(), body, null,
                TEXT_HTML);
        DocumentKind kind = DocumentKind.of(TEXT_HTML, body);
        FetchInfo info = new FetchInfo(browser.fetch().fetcher(), List.of(), at, at, 0,
                java.util.OptionalInt.empty(), Map.of(), Map.of(), TEXT_HTML, nanos, Map.of(), kind.label());
        // a journey's URLs read no secret, setting or call, so they are shown as they are
        return new Fetched(response, info, info.finalUrl(), new Fetched.Shown(info.url(), info.finalUrl()), null,
                Doc.response(body, kind));
    }

    // the page as a function's response: in memory, within the most of a body, its kind from its type or its bytes
    private Fetched fetched(io.descoped.dc.api.fetch.Fetched page, long nanos) {
        byte[] body = body(page);
        String contentType = page.contentType().orElse(TEXT_HTML);
        Headers headers = new Headers(page.headers());
        FetchedResponse response = new FetchedResponse(page.finalUrl().toString(), headers, page.status(), body,
                null, contentType);
        DocumentKind kind = DocumentKind.of(contentType, body);
        // a journey's URLs read no secret, setting or call, so they are shown as they are; the page the browser ended
        // on at another origin than the journey's (where a redirect led it) is stored and shown by its origin alone
        String at = page.finalUrl().toString();
        String ended = Origins.sameOrigin(at, url.toString()) ? at : Origins.originAlone(at);
        FetchInfo info = new FetchInfo(browser.fetch().fetcher(), List.of(), url.toString(), ended, 0, page.status(),
                Map.of(), settings.masking().headers(headers).asMap(), contentType, nanos, page.details(),
                kind.label());
        return new Fetched(response, info, at, new Fetched.Shown(info.url(), ended), null, Doc.response(body, kind));
    }

    // the bytes of the page, read from its file when it gave one, which is deleted
    private byte[] body(io.descoped.dc.api.fetch.Fetched page) {
        Path file = page.file().orElse(null);
        try {
            long size = file == null ? page.bytes().orElseThrow().length : Files.size(file);
            if (size > settings.maxBodyBytes()) {
                throw ResponseRefusedException.tooLarge(settings.maxBodyBytes(), Settings.MAX_BODY_BYTES);
            }
            return file == null ? page.bytes().orElseThrow() : Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (file != null) {
                delete(file);
            }
        }
    }

    // a run that stores what a login from a journey reads, or what follows a typed secret, stores it encrypted
    private static void requireEncrypted(Specification model, Journey journey, InBrowser browser,
                                         ConfigurationMap configuration) {
        boolean login = model.logins().stream().anyMatch(each -> each instanceof JourneyLogin from
                && from.journey().equals(journey.id()) || each instanceof OAuthLogin oauth
                && journey.id().equals(oauth.journey()));
        boolean types = browser.steps().stream().anyMatch(TypeSecret.class::isInstance);
        if ((login || types) && !named(configuration, ENCRYPTION_KEYS)) {
            throw new RunFailedException(NOT_ENCRYPTED + ": The journey " + journey.id() + (login ? " provides a login"
                    + " its session" : " types a secret") + ", and its topic is not encrypted: a run of it requires "
                    + ENCRYPTION_KEYS);
        }
    }

    private static boolean named(ConfigurationMap configuration, String key) {
        String value = configuration.asMap().get(key);
        return value != null && !value.isBlank();
    }

    // the origins the operator allows a journey's browser to open; none when the list is not set
    private static Set<Origin> allowed(ConfigurationMap configuration) {
        String listed = configuration.asMap().get(ALLOWED_ORIGINS);
        Set<Origin> allowed = new LinkedHashSet<>();
        if (listed == null) {
            return allowed;
        }
        for (String entry : listed.split(",")) {
            String origin = entry.strip();
            if (origin.isEmpty()) {
                continue;
            }
            if (!Origin.isOrigin(origin)) {
                throw new RunFailedException(ALLOWED_ORIGINS + " lists what is not an origin: http:// or https://, a"
                        + " host and an optional port, with no path, query or fragment");
            }
            allowed.add(Origin.of(origin));
        }
        return allowed;
    }

    // a URL of the journey, filled in, the source's URL before one that starts with '/'; its origin one the operator
    // allows
    private static URI url(Journey journey, Value value, String source, Values values, Map<String, Object> parameters,
                           String field, String what, Set<Origin> allowed) {
        String filled = values.fillPublic(value, parameters, journey.id() + "." + field);
        if (filled.startsWith("/")) {
            if (source == null) {
                throw new RunFailedException("The URL of " + what + " of the journey " + journey.id() + " starts with"
                        + " /, which is relative to the source, and the specification has no source");
            }
            filled = source + filled;
        }
        Origin origin = Origin.of(filled);
        if (origin == null) {
            throw new RunFailedException("The URL of " + what + " of the journey " + journey.id() + " is not an"
                    + " absolute http or https URL");
        }
        if (!allowed.contains(origin)) {
            throw new RunFailedException(ORIGIN_NOT_ALLOWED + ": The journey " + journey.id() + " opens " + origin
                    + " (" + what + "), which the operator does not allow: " + ALLOWED_ORIGINS
                    + (allowed.isEmpty() ? " is not set" : " does not list it"));
        }
        try {
            return URI.create(filled);
        } catch (IllegalArgumentException _) {
            throw new RunFailedException("The URL of " + what + " of the journey " + journey.id() + " is not one");
        }
    }

    // a selector: the text of a query of css, which the checks made it
    private static String selector(Query query) {
        if (query instanceof LanguageQuery(_, var text, _, _)) {
            return text;
        }
        throw new IllegalStateException("A checked journey's selector is a query of css");
    }

    @Override
    public String toString() {
        return "JourneyRun[" + journey.id() + ", steps=" + steps + "]";
    }
}
