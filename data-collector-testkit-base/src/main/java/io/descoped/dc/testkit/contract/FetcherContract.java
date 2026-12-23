package io.descoped.dc.testkit.contract;

import io.descoped.dc.api.fetch.AdmissionRefusedException;
import io.descoped.dc.api.fetch.AdmittedRequest;
import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.fetch.FetchRequest;
import io.descoped.dc.api.fetch.Fetched;
import io.descoped.dc.api.fetch.Fetcher;
import io.descoped.dc.api.fetch.FetcherContext;
import io.descoped.dc.api.fetch.FetcherOption;
import io.descoped.dc.api.fetch.FetcherProvider;
import io.descoped.dc.api.fetch.RequestAdmission;
import io.descoped.dc.api.fetch.SecretInput;
import io.descoped.dc.api.fetch.Session;
import io.descoped.dc.api.fetch.SessionRedirect;
import io.descoped.dc.api.fetch.SessionRequest;
import io.descoped.dc.api.fetch.SessionWait;
import io.descoped.dc.testkit.log.CapturedLog;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * What every fetcher does, as tests: a provider's test class extends it, gives the provider and the options that make
 * its fetcher answer as each test asks ({@link Ask}), and passes. The contract fetches from a {@link ContractSite} of
 * its own, as dc calls a fetcher: it opens one per run with a {@link FetcherContext}, gives it each attempt as a
 * {@link FetchRequest} on a thread of its own, interrupts that thread when the attempt takes longer than the timeout,
 * and closes the fetcher when the run ends. dc relies on it in this way:
 * <ul>
 *     <li><b>{@code open} and {@code close} once a run.</b> A provider opens a fetcher for each run, two runs at once
 *     each have their own, opening one sends nothing, and closing one leaves the other's at work.</li>
 *     <li><b>A body as bytes or a file, the file deleted when dc says.</b> What is fetched has its body either as bytes
 *     or in a file, never both; a file is one only its owner can read, and it is dc's once it is given: it is still
 *     there after the fetcher is closed, until dc deletes it.</li>
 *     <li><b>A timeout honoured.</b> An attempt slower than the timeout ends soon after dc interrupts it at the
 *     timeout; a fetcher that cannot be slow answers within the timeout.</li>
 *     <li><b>An interrupt answered.</b> An interrupted fetch ends at once: it throws an
 *     {@link InterruptedException}, or, whatever it does, keeps the thread's interrupt, so the run sees that it
 *     stopped.</li>
 *     <li><b>No redirect followed, the request's headers only to the request's origin.</b> A fetcher gives a redirect
 *     as its answer, its status and its {@code Location}, and never sends a request to where it leads: dc follows
 *     it, one hop at a time, under its host limiter, the origins of the credentials and its address guard, with the
 *     same fetcher. A fetcher that sends no request (it answers from elsewhere) sends none to either origin.</li>
 *     <li><b>The most of a body held.</b> A fetcher that reads more of a document than
 *     {@link FetcherContext#maxBodyBytes()} stops and throws a {@link BodyTooLargeException}, in memory or in its
 *     file, with no secret in its message: dc counts a body only after the fetch returns, so a fetcher that reads
 *     it whole holds an answer of any size in the server's heap.</li>
 *     <li><b>A secret never shown.</b> A header's value (here a secret) is never in a line the fetcher logs (all its
 *     levels are read, {@link CapturedLog}), in a failure's message or its causes', in what it reports of the fetch
 *     ({@link Fetched#details()}, which the manifest writes) or in the text of what it gives.</li>
 *     <li><b>What is fetched is what dc and the manifest read.</b> With a status or without one, it has the URL it
 *     ended at, its headers, a content type dc can read, and its details, from which dc makes the {@link FetchInfo}
 *     of the manifest.</li>
 *     <li><b>A request of its own waits for dc's host limiter.</b> A fetcher that makes requests of its own (a
 *     browser, for a page's scripts, which {@link #makesRequestsOfItsOwn} says) asks dc to admit each before it sends
 *     it ({@link FetcherContext#admit}), for the attempt dc gave it, tells its answer, and gives its place back
 *     before the fetch returns; one dc refuses is never sent, and the fetch goes on without it. One that makes none
 *     admits none.</li>
 *     <li><b>A browser session types a secret only where it may go, and reads no page it typed into.</b> A fetcher
 *     whose provider offers sessions ({@link FetcherProvider#sessions()}, which {@link #sessionOptions} gives the
 *     options of, or {@link #sessionsTypeNothing} says why they type nothing) asks a {@link SecretInput} whether it may go to the page's origin before it reads it, and reads none
 *     that may not; it reads one that may once, on the thread that typed, from native memory; it gives neither the
 *     page nor the cookies while the top document is the one it typed into, even after a wait on it matched, and both
 *     once it has gone to another page; and the secret is never in a failure's message or a line it logs.</li>
 * </ul>
 * A fetcher also gives each body decoded: dc decodes a content coding only for its own {@code http}, and sends a
 * fetcher no {@code Accept-Encoding}, so a fetcher that speaks HTTP asks for the codings it can decode and decodes them
 * itself, as bytes or into the file it gives. The contract's site answers without a coding, so no test here holds it.
 * <p>
 * A fetcher that cannot answer as a test asks (one that never gives a file, or cannot be slow) says so by giving no
 * options for that {@link Ask}; the test then holds what follows from it. A fetcher that sends no request to the
 * origin of its URL says so with {@link #sendsRequests()}.
 */
public abstract class FetcherContract {

    private static final Pattern NAME = Pattern.compile("[A-Za-z_][A-Za-z0-9_-]*");
    private static final Pattern MEDIA_TYPE = Pattern.compile("[A-Za-z0-9!#$&^_.+-]+/[A-Za-z0-9!#$&^_.+-].*");
    private static final Duration TIMEOUT = Duration.ofSeconds(1);
    // how long a fetch may go on after it is interrupted
    private static final Duration ENDS_WITHIN = Duration.ofSeconds(5);
    private static final String SECRET_HEADER = "X-Contract-Secret";
    private static final long MOST_OF_A_BODY = 1L << 20;

    private ContractSite site;
    private String secret;
    private final List<Path> files = new CopyOnWriteArrayList<>();

    /**
     * Creates the contract's tests.
     */
    protected FetcherContract() {
        // the subclass gives the provider and its options
    }

    /**
     * What a test asks the fetcher to do.
     */
    public enum Ask {
        /**
         * Answer with the site's document, {@code /page.json}, as it answers by default.
         */
        PAGE,
        /**
         * Answer with the site's document, its body in a file.
         */
        FILE,
        /**
         * Answer {@code /slow}, later than the timeout of the run: a minute after.
         */
        SLOW,
        /**
         * Fail the fetch of {@code /fail}, with no answer.
         */
        FAIL,
        /**
         * Fetch {@code /redirect}, which the site's origin answers with a redirect to its other origin: the fetcher
         * gives the redirect, and follows it not.
         */
        REDIRECT,
        /**
         * Fetch {@code /own}, an HTML page that asks for its script, {@code /own.js}, at the site's origin
         * ({@link ContractSite#OWN_PAGE}): a fetcher that makes requests of its own (a browser) asks for it, and
         * waits until its page is done with it.
         */
        OWN
    }

    /**
     * The provider.
     *
     * @return a new instance of the provider, as the service loader makes it
     */
    protected abstract FetcherProvider provider();

    /**
     * The options of a request through the fetcher that make it answer as a test asks, as a text would give them.
     *
     * @param ask  what the test asks
     * @param site the site the test fetches from
     * @return the options, by their names; or empty when the fetcher cannot answer so
     */
    protected abstract Optional<Map<String, Object>> options(Ask ask, ContractSite site);

    /**
     * Whether the fetcher sends a request to the origin of the request's URL, as {@code http} or a browser does; a
     * fetcher that answers from elsewhere (a folder, a script) sends none.
     *
     * @return {@code true} when it sends requests
     */
    protected abstract boolean sendsRequests();

    /**
     * Whether the fetcher makes requests of its own, besides the one dc gives it, as a browser does for a page's
     * scripts, styles and images: each such request waits for dc's host limiter ({@link FetcherContext#admit}). A
     * fetcher that says so answers {@link Ask#OWN}; one that makes none admits none.
     *
     * @return {@code true} when it makes requests of its own
     */
    protected abstract boolean makesRequestsOfItsOwn();

    /**
     * The loggers the fetcher logs under, which the contract reads, at every level, for a secret: those of the
     * libraries it fetches with, besides its own.
     *
     * @return the names of the loggers; the package of the provider by default
     */
    protected List<String> loggers() {
        return List.of(provider().getClass().getPackageName());
    }

    /**
     * The options of a browser session through the fetcher, at the site's session pages ({@code /session/login} and
     * {@code /session/next}, {@link ContractSite#SESSION_LOGIN} and {@link ContractSite#SESSION_NEXT}), when its
     * provider offers sessions; a provider whose browser does not fetch them from the site (a scripted one) serves them
     * at those URLs.
     *
     * @param site the site the test opens its sessions at
     * @return the options, by their names; or empty when the provider offers no sessions, the default
     */
    protected Optional<Map<String, Object>> sessionOptions(ContractSite site) {
        return Optional.empty();
    }

    /**
     * Why the provider's sessions type no secret, when it offers sessions that run no browser (a test's double, whose
     * {@code type} fails): it then gives no options of a session, and the session point holds only that it says why.
     *
     * @return why; empty by default, for a provider whose sessions type and one that offers none
     */
    protected Optional<String> sessionsTypeNothing() {
        return Optional.empty();
    }

    /**
     * The configuration of a run, as dc gives a fetcher its {@code data.collector.*} keys: what the fetcher needs to
     * reach what it fetches through (a browser's endpoint), never a secret.
     *
     * @return the keys and their values; none by default
     */
    protected Map<String, String> configuration() {
        return Map.of();
    }

    /**
     * Starts the site of a test.
     */
    @BeforeEach
    public void startSite() {
        site = ContractSite.start();
        secret = Leaks.secret();
    }

    /**
     * Stops the site of a test, and deletes the files fetchers gave in it.
     *
     * @throws IOException when a file cannot be deleted
     */
    @AfterEach
    public void stopSite() throws IOException {
        for (Path file : files) {
            Files.deleteIfExists(file);
        }
        site.close();
    }

    private static String path(Ask ask) {
        return switch (ask) {
            case PAGE, FILE -> "/page.json";
            case SLOW -> "/slow";
            case FAIL -> "/fail";
            case REDIRECT -> "/redirect";
            case OWN -> "/own";
        };
    }

    // the context of a run: the most of a body is far above the site's documents, a request a fetcher makes of its
    // own may go to the site's origin alone, as dc's guard lets none go to a loopback address the text does not write,
    // and each one is admitted at once, and kept
    private FetcherContext context() {
        return context(new Admissions(false));
    }

    private FetcherContext context(Admissions admissions) {
        return context(admissions, MOST_OF_A_BODY);
    }

    private FetcherContext context(Admissions admissions, long most) {
        String origin = origin(site.url("/"));
        return new FetcherContext(TIMEOUT, "data-collector-contract", most,
                url -> origin.equals(origin(url)), admissions, configuration());
    }

    private static String origin(URI url) {
        return url.getScheme() + "://" + url.getRawAuthority();
    }

    private FetchRequest request(Ask ask, Map<String, Object> options) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        headers.put(SECRET_HEADER, List.of(secret));
        headers.put("User-Agent", List.of("data-collector-contract"));
        return new FetchRequest("GET", site.url(path(ask)), headers, new byte[0], options, 1);
    }

    private Optional<FetchRequest> request(Ask ask) {
        return options(ask, site).map(options -> request(ask, options));
    }

    // a fetch, the file it gave kept to delete when the test ends
    private Fetched fetch(Fetcher fetcher, FetchRequest request) throws IOException, InterruptedException {
        Fetched fetched = fetcher.fetch(request);
        assertNotNull(fetched, "a fetch returns what it fetched, or throws");
        fetched.file().ifPresent(files::add);
        return fetched;
    }

    // the body of what was fetched, from its bytes or its file
    private static byte[] body(Fetched fetched) {
        assertNotEquals(fetched.bytes().isPresent(), fetched.file().isPresent(),
                "the body is bytes or a file, never both and never neither");
        return fetched.bytes().orElseGet(() -> {
            try {
                return Files.readAllBytes(fetched.file().orElseThrow());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /**
     * The provider's name is a name of the text, its version and meaning are given, and its options are named once
     * each, the same each time they are asked.
     */
    @Test
    public void thatTheProviderSaysWhatItIs() {
        FetcherProvider provider = provider();
        assertTrue(provider.name() != null && NAME.matcher(provider.name()).matches(),
                () -> "the name is valid in a specification: " + provider.name());
        assertNotNull(provider.version(), "a version");
        assertFalse(provider.meaning() == null || provider.meaning().isBlank(), "a meaning");
        Set<String> names = new HashSet<>();
        for (FetcherOption option : provider.options()) {
            assertTrue(NAME.matcher(option.name()).matches(), () -> "an option's name is a name: " + option.name());
            assertTrue(names.add(option.name()), () -> "an option is named once: " + option.name());
        }
        assertEquals(provider.options(), provider().options(), "the options are the same each time");
        assertNotNull(provider.check(Map.of()), "a check returns a list");
    }

    /**
     * A provider opens a fetcher for each run: opening one sends nothing, two runs at once each fetch with theirs, and
     * closing one leaves the other at work.
     *
     * @throws Exception when a fetch fails
     */
    @Test
    @Timeout(60)
    public void thatAFetcherIsOpenedAndClosedOnceARun() throws Exception {
        FetchRequest page = request(Ask.PAGE).orElseThrow(() -> new AssertionError("every fetcher fetches a page"));
        FetcherProvider provider = provider();
        Fetcher first = provider.open(context());
        Fetcher second = provider.open(context());
        // each is closed once, as dc closes a run's fetcher, also when the test fails
        boolean firstClosed = false;
        try {
            assertNotNull(first, "a fetcher is opened");
            assertNotNull(second, "a fetcher is opened");
            assertEquals(List.of(), site.received(), "opening a fetcher sends nothing");
            assertArrayEquals(ContractSite.PAGE, body(fetch(first, page)));
            assertArrayEquals(ContractSite.PAGE, body(fetch(second, page)));
            firstClosed = true;
            first.close();
            assertArrayEquals(ContractSite.PAGE, body(fetch(second, page)), "a run's fetcher works on when another"
                    + " run's is closed");
        } finally {
            if (!firstClosed && first != null) {
                first.close();
            }
            if (second != null) {
                second.close();
            }
        }
    }

    /**
     * The body is bytes or a file; a file is its owner's alone, and is still there when the fetcher is closed, until
     * dc deletes it.
     *
     * @throws Exception when a fetch fails
     */
    @Test
    @Timeout(60)
    public void thatABodyIsBytesOrAFileThatDcDeletes() throws Exception {
        FetcherProvider provider = provider();
        Fetcher fetcher = provider.open(context());
        Fetched page;
        Fetched inFile = null;
        try {
            page = fetch(fetcher, request(Ask.PAGE).orElseThrow());
            Optional<FetchRequest> file = request(Ask.FILE);
            if (file.isPresent()) {
                inFile = fetch(fetcher, file.get());
                assertTrue(inFile.file().isPresent(), "a body requested as a file is in a file");
                assertArrayEquals(ContractSite.PAGE, body(inFile));
                assertOwnersAlone(inFile.file().get());
                Files.delete(inFile.file().get());
                assertArrayEquals(ContractSite.PAGE, body(fetch(fetcher, file.get())),
                        "a fetch after dc deleted a file works");
            }
        } finally {
            fetcher.close();
        }
        assertArrayEquals(ContractSite.PAGE, body(page));
        if (inFile == null) {
            assertTrue(page.bytes().isPresent(), "a fetcher that never returns a file returns bytes");
        }
        for (Path given : files) {
            if (inFile != null && given.equals(inFile.file().get())) {
                continue;
            }
            assertTrue(Files.exists(given), "a file returned to dc exists after the fetcher is closed, until dc"
                    + " deletes it");
        }
    }

    /**
     * A body over the most dc gave the fetcher ({@link FetcherContext#maxBodyBytes()}) is refused with a
     * {@link BodyTooLargeException} that shows no secret, whether the fetcher keeps its body in memory or in a file.
     *
     * @throws Exception when a fetch fails otherwise
     */
    @Test
    @Timeout(60)
    public void thatABodyOverTheMostIsRefused() throws Exception {
        FetcherProvider provider = provider();
        for (Ask ask : List.of(Ask.PAGE, Ask.FILE)) {
            Optional<FetchRequest> request = request(ask);
            if (request.isEmpty()) {
                continue;
            }
            Fetcher fetcher = provider.open(context(new Admissions(false), ContractSite.PAGE.length - 1L));
            try {
                BodyTooLargeException refused = assertThrows(BodyTooLargeException.class,
                        () -> fetch(fetcher, request.get()), "a body of " + ContractSite.PAGE.length + " bytes, over"
                                + " the maximum of " + (ContractSite.PAGE.length - 1) + ", requested as " + ask);
                assertFalse(String.valueOf(refused.getMessage()).contains(secret),
                        "a refusal shows no secret");
            } finally {
                fetcher.close();
            }
        }
    }

    private static void assertOwnersAlone(Path file) throws IOException {
        assertTrue(Files.isRegularFile(file) && Files.isReadable(file), "dc can read the file of a body");
        PosixFileAttributeView posix = Files.getFileAttributeView(file, PosixFileAttributeView.class);
        if (posix != null) {
            Set<PosixFilePermission> others = EnumSet.of(PosixFilePermission.GROUP_READ,
                    PosixFilePermission.GROUP_WRITE, PosixFilePermission.OTHERS_READ, PosixFilePermission.OTHERS_WRITE);
            Set<PosixFilePermission> permissions = posix.readAttributes().permissions();
            permissions.retainAll(others);
            assertEquals(Set.of(), permissions, "only the owner can read the file of a body");
        }
    }

    /**
     * An attempt slower than the timeout ends soon after dc interrupts it at the timeout; a fetcher that cannot be
     * slow answers within the timeout.
     *
     * @throws Exception when the fetch of a page fails
     */
    @Test
    @Timeout(60)
    public void thatATimeoutIsHonoured() throws Exception {
        Fetcher fetcher = provider().open(context());
        try {
            Optional<FetchRequest> slow = request(Ask.SLOW);
            if (slow.isPresent()) {
                Ending ending = fetchInterrupted(fetcher, slow.get(), TIMEOUT);
                ending.assertAnswered("an attempt slower than its timeout");
            } else {
                FetchRequest page = request(Ask.PAGE).orElseThrow();
                for (int attempt = 0; attempt < 3; attempt++) {
                    long start = System.nanoTime();
                    body(fetch(fetcher, page));
                    Duration took = Duration.ofNanos(System.nanoTime() - start);
                    assertTrue(took.compareTo(TIMEOUT) < 0, () -> "a fetcher that cannot be slow returns within the"
                            + " timeout: it took " + took);
                }
            }
        } finally {
            fetcher.close();
        }
    }

    /**
     * An interrupted fetch ends at once: it throws an {@link InterruptedException}, or keeps the thread's interrupt.
     *
     * @throws Exception when a thread cannot be waited for
     */
    @Test
    @Timeout(60)
    public void thatAnInterruptIsAnswered() throws Exception {
        Fetcher fetcher = provider().open(context());
        try {
            Optional<FetchRequest> slow = request(Ask.SLOW);
            if (slow.isPresent()) {
                fetchInterrupted(fetcher, slow.get(), Duration.ofMillis(200))
                        .assertAnswered("a fetch interrupted as its run stops");
            }
            FetchRequest page = request(Ask.PAGE).orElseThrow();
            fetchInterrupted(fetcher, slow.orElse(page), Duration.ZERO)
                    .assertAnswered("a fetch on a thread that is interrupted already");
        } finally {
            fetcher.close();
        }
    }

    /**
     * How a fetch on a thread of its own ended.
     *
     * @param ended       whether it ended in time
     * @param sent        whether it was interrupted before it ended; a fetch that ended by its own timeout was not
     * @param interrupted whether it threw an {@link InterruptedException}
     * @param kept        whether the thread's interrupt was set when it ended
     * @param failure     what it threw, or {@code null}
     */
    private record Ending(boolean ended, boolean sent, boolean interrupted, boolean kept, Throwable failure) {

        void assertAnswered(String what) {
            assertTrue(ended, () -> what + " ends within " + ENDS_WITHIN + " of its interrupt");
            assertTrue(!sent || interrupted || kept, () -> what + " throws an InterruptedException or keeps the"
                    + " interrupt; it" + (failure == null ? " returned" : " threw " + failure.getClass().getName())
                    + " and cleared it");
        }
    }

    // a fetch on a thread of its own, interrupted after a while, as dc does at a timeout or when a run stops; at once,
    // when the while is zero
    private Ending fetchInterrupted(Fetcher fetcher, FetchRequest request, Duration after) throws Exception {
        AtomicBoolean sent = new AtomicBoolean(after.isZero());
        CompletableFuture<Ending> ending = new CompletableFuture<>();
        Thread thread = Thread.ofPlatform().name("dc-contract-fetch").start(() -> {
            if (after.isZero()) {
                Thread.currentThread().interrupt();
            }
            Throwable failure = null;
            boolean interrupted = false;
            boolean keptWithTheException = false;
            try {
                fetch(fetcher, request);
            } catch (InterruptedException e) {
                interrupted = true;
                failure = e;
                keptWithTheException = Thread.currentThread().isInterrupted();
                // the thread ends here; its interrupt is set again, as the contract asks of a fetcher
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException e) {
                failure = e;
            } catch (Error e) {
                ending.completeExceptionally(e);
                return;
            }
            boolean kept = interrupted ? keptWithTheException : Thread.currentThread().isInterrupted();
            ending.complete(new Ending(true, sent.get(), interrupted, kept, failure));
        });
        if (!after.isZero()) {
            try {
                return ending.get(after.toMillis(), TimeUnit.MILLISECONDS);
            } catch (TimeoutException _) {
                sent.set(true);
                thread.interrupt();
            }
        }
        try {
            return ending.get(ENDS_WITHIN.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException _) {
            thread.interrupt();
            return new Ending(false, true, false, false, null);
        } catch (ExecutionException e) {
            if (e.getCause() instanceof Error error) {
                throw error;
            }
            throw e;
        }
    }

    /**
     * The headers of a request go only to its origin, and a fetcher follows no redirect: it gives the redirect as its
     * answer, with its status and its {@code Location}, and sends nothing to the other origin; a fetcher that sends no
     * request sends none anywhere.
     */
    @Test
    @Timeout(60)
    public void thatHeadersGoOnlyToTheOriginOfTheRequestAndNoRedirectIsFollowed() {
        Fetcher fetcher = provider().open(context());
        try {
            try {
                body(fetch(fetcher, request(Ask.PAGE).orElseThrow()));
            } catch (IOException e) {
                fail("the fetch of a page failed with " + e.getClass().getName(), e);
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
                fail("the fetch of a page was interrupted");
            }
            Optional<FetchRequest> redirect = request(Ask.REDIRECT);
            if (redirect.isPresent()) {
                try {
                    Fetched given = fetch(fetcher, redirect.get());
                    body(given);
                    assertEquals(OptionalInt.of(302), given.status(), "a fetcher returns the redirect as its response");
                    assertTrue(given.headers().entrySet().stream().anyMatch(header -> "location".equalsIgnoreCase(
                            header.getKey()) && header.getValue().contains(site.otherUrl("/landing").toString())),
                            "a fetcher returns the redirect's Location");
                } catch (IOException e) {
                    fail("the fetch of a redirect failed with " + e.getClass().getName(), e);
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                    fail("a fetch of a redirect was interrupted");
                }
            }
        } finally {
            fetcher.close();
        }
        List<ContractSite.Received> received = site.received();
        if (sendsRequests()) {
            assertTrue(headersAt(received, "origin").stream().anyMatch(headers -> headers.containsKey(
                    SECRET_HEADER.toLowerCase(Locale.ROOT))),
                    "a fetcher that sends requests sends the request's headers to its origin");
        } else {
            assertEquals(List.of(), received, "a fetcher that sends no request sends none to either origin");
        }
        assertEquals(List.of(), headersAt(received, "other"), "a fetcher follows no redirect to the other origin");
    }

    private static List<Map<String, List<String>>> headersAt(List<ContractSite.Received> received, String origin) {
        return received.stream().filter(request -> request.origin().equals(origin))
                .map(ContractSite.Received::headers).toList();
    }

    /**
     * The value of a header, a secret, is never in a line the fetcher logs, in a failure's message or its causes', in
     * the details it reports, or in the text of what it gives.
     *
     * @throws Exception when a thread cannot be waited for
     */
    @Test
    @Timeout(60)
    public void thatASecretIsNeverShown() throws Exception {
        FetcherProvider provider = provider();
        try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new))) {
            Fetcher fetcher = provider.open(context());
            try {
                Fetched page = fetch(fetcher, request(Ask.PAGE).orElseThrow());
                assertFalse(page.toString().contains(secret), "the string form of what is fetched shows no secret");
                assertFalse(page.details().values().stream().anyMatch(value -> value.contains(secret)),
                        "the details of a fetch contain no secret");
                Optional<FetchRequest> failing = request(Ask.FAIL);
                if (failing.isPresent()) {
                    Exception thrown = assertThrows(Exception.class, () -> fetch(fetcher, failing.get()),
                            "a fetch that fails");
                    assertTrue(thrown instanceof IOException || thrown instanceof RuntimeException,
                            () -> "a fetch fails with an IOException or a RuntimeException: " + thrown.getClass());
                    Leaks.assertNotShown(thrown, List.of(secret), "a fetch that fails");
                }
                Optional<FetchRequest> slow = request(Ask.SLOW);
                if (slow.isPresent()) {
                    Ending ending = fetchInterrupted(fetcher, slow.get(), Duration.ofMillis(200));
                    if (ending.failure() != null) {
                        Leaks.assertNotShown(ending.failure(), List.of(secret), "a fetch that is interrupted");
                    }
                }
            } finally {
                fetcher.close();
            }
            Leaks.assertNotLogged(log, List.of(secret));
        }
    }

    /**
     * What is fetched, with a status or without one, has what dc reads and the manifest writes: the URL it ended at,
     * a status in its range when there is one, its headers, a content type dc can read, and details of plain text,
     * from which dc makes its {@link FetchInfo}.
     *
     * @throws Exception when a fetch fails
     */
    @Test
    @Timeout(60)
    public void thatWhatIsFetchedIsWhatDcReads() throws Exception {
        FetcherProvider provider = provider();
        Fetcher fetcher = provider.open(context());
        try {
            List<FetchRequest> requests = new ArrayList<>();
            requests.add(request(Ask.PAGE).orElseThrow());
            request(Ask.FILE).ifPresent(requests::add);
            for (FetchRequest request : requests) {
                long start = System.nanoTime();
                Fetched fetched = fetch(fetcher, request);
                long took = System.nanoTime() - start;
                assertArrayEquals(ContractSite.PAGE, body(fetched));
                URI finalUrl = fetched.finalUrl();
                assertTrue(finalUrl.isAbsolute(), () -> "the URL a fetch ended at is absolute: " + finalUrl);
                OptionalInt status = fetched.status();
                status.ifPresent(code -> assertTrue(code >= 100 && code <= 599, () -> "a status of HTTP: " + code));
                fetched.headers().forEach((name, values) -> assertFalse(name.isBlank(), "a header has a name"));
                String contentType = fetched.contentType().orElseGet(() -> contentType(fetched.headers()));
                assertTrue(contentType == null || MEDIA_TYPE.matcher(contentType).matches(),
                        () -> "the content type is a media type: " + contentType);
                fetched.details().forEach((name, value) -> assertFalse(name.isBlank(), "a detail has a name"));
                FetchInfo info = new FetchInfo(provider.name(), List.of(), request.url().toString(),
                        finalUrl.toString(), 0, status, Map.of(), fetched.headers(),
                        contentType == null ? "application/octet-stream" : contentType, took, fetched.details(), null);
                assertFalse(info.toString().contains(secret), "the record of a fetch shows no secret");
            }
        } finally {
            fetcher.close();
        }
    }

    /**
     * A request a fetcher makes of its own waits for dc's host limiter: each is admitted, for the attempt dc gave the
     * fetcher, before it is sent, and given back with its answer before the fetch returns; one dc refuses is never
     * sent, and the fetch goes on without it. A fetcher that makes none admits none.
     *
     * @throws Exception when a fetch fails
     */
    @Test
    @Timeout(60)
    public void thatARequestOfItsOwnWaitsForDcsHostLimiter() throws Exception {
        FetcherProvider provider = provider();
        if (!makesRequestsOfItsOwn()) {
            Admissions admissions = new Admissions(false);
            Fetcher fetcher = provider.open(context(admissions));
            try {
                body(fetch(fetcher, request(Ask.PAGE).orElseThrow()));
            } finally {
                fetcher.close();
            }
            assertEquals(List.of(), admissions.asked(), "a fetcher that makes no request of its own admits none");
            return;
        }
        FetchRequest own = request(Ask.OWN).orElseThrow(() -> new AssertionError("a fetcher that makes requests of"
                + " its own fetches a page that requests one"));
        Admissions admitting = new Admissions(false);
        Fetcher fetcher = provider.open(context(admitting));
        try {
            body(fetch(fetcher, own));
            // read before the fetcher is closed: a place given back at its close is held while the next pages wait
            List<Asked> asked = admitting.asked();
            assertEquals(List.of("/own.js"), asked.stream().map(request -> request.url().getPath()).toList(),
                    "the page's script is admitted");
            for (Asked request : asked) {
                assertEquals(own.url(), request.page().url(), "a request is admitted for the attempt dc gave");
                assertEquals(200, request.status(), "its response is reported, and its permit released, before the"
                        + " fetch returns");
            }
        } finally {
            fetcher.close();
        }
        assertEquals(1, sentOwn(), "the script admitted is sent");

        Admissions refusing = new Admissions(true);
        fetcher = provider.open(context(refusing));
        try {
            Fetched page = fetch(fetcher, own);
            assertTrue(body(page).length > 0, "the page is returned without a request dc refused");
        } finally {
            fetcher.close();
        }
        assertEquals(1, refusing.asked().size(), "the script is requested");
        assertEquals(1, sentOwn(), "a request dc refused is never sent");
    }

    // the requests for the own page's script the site got
    private long sentOwn() {
        return site.received().stream().filter(request -> request.origin().equals("origin")
                && request.path().equals("/own.js")).count();
    }

    /**
     * A browser session types a secret only into a page of an origin it may go to, reads it once, on the thread that
     * typed, from native memory, gives neither the page nor the cookies of the document it typed into, even after a
     * wait on it matched, gives both once it has gone to another page, and never shows the secret. A provider that
     * offers sessions gives their options, or says why its sessions type nothing, and one that offers none gives
     * none.
     *
     * @throws Exception when a session fails where it should not
     */
    @Test
    @Timeout(120)
    public void thatASessionTypesASecretOnlyWhereItMayGoAndReadsNoPageTypedInto() throws Exception {
        FetcherProvider provider = provider();
        Optional<Map<String, Object>> options = sessionOptions(site);
        Optional<String> typesNothing = sessionsTypeNothing();
        if (typesNothing.isPresent()) {
            assertTrue(provider.sessions(), "only a provider that offers sessions has sessions that type nothing");
            assertTrue(options.isEmpty(), "a provider whose sessions type nothing returns no options of one");
            assertFalse(typesNothing.get().isBlank(), "and states why");
            return;
        }
        assertEquals(provider.sessions(), options.isPresent(), "a provider that offers sessions returns the options of"
                + " one, and one that offers none returns none");
        if (options.isEmpty()) {
            return;
        }
        SessionRequest login = new SessionRequest(site.url("/session/login"), options.get());
        URI origin = URI.create(origin(login.url()));
        String field = "#contract-field";
        try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new))) {
            Fetcher fetcher = provider.open(context());
            try {
                try (ContractSecret nowhere = new ContractSecret(secret, _ -> false);
                     Session session = fetcher.session(login)) {
                    IOException refused = assertThrows(IOException.class, () -> session.type(field, nowhere));
                    assertTrue(nowhere.asked() > 0, "the secret is asked whether it may go to the page");
                    assertEquals(0, nowhere.reads(), "a secret that may not go to the page is not read");
                    Leaks.assertNotShown(refused, List.of(secret), "a type refused");
                }
                try (ContractSecret bound = new ContractSecret(secret, origin::equals);
                     Session session = fetcher.session(login)) {
                    session.type(field, bound);
                    assertEquals(1, bound.reads(), "the secret is read once");
                    assertTrue(bound.onItsThread(), "the secret is read on the thread that typed");
                    assertTrue(session.waitFor(new SessionWait.Element("#copy"), Duration.ofSeconds(10)),
                            "the page copied what was typed");
                    IOException page = assertThrows(IOException.class, session::page, "the page typed into");
                    Leaks.assertNotShown(page, List.of(secret), "a page refused");
                }
                try (ContractSecret bound = new ContractSecret(secret, origin::equals);
                     Session session = fetcher.session(login)) {
                    session.type(field, bound);
                    IOException cookies = assertThrows(IOException.class, () -> session.cookies(List.of(origin)),
                            "the cookies of the document typed into");
                    Leaks.assertNotShown(cookies, List.of(secret), "cookies refused");
                }
                try (ContractSecret bound = new ContractSecret(secret, origin::equals);
                     Session session = fetcher.session(login)) {
                    session.type(field, bound);
                    session.go(site.url("/session/next"));
                    Fetched next = session.page();
                    String html = new String(next.bytes().orElseThrow(), StandardCharsets.UTF_8);
                    assertTrue(html.contains("id=\"next\""), "the page after the login is read: " + html);
                    assertFalse(html.contains(secret));
                    assertNotNull(session.cookies(List.of(origin)), "the cookies after the login are read");
                }
            } finally {
                fetcher.close();
            }
            Leaks.assertNotLogged(log, List.of(secret));
        }
    }

    /**
     * A session opened to catch a login's redirect catches the navigation to the redirect URI with the request's
     * state, before the browser sends it: the site never gets the code, and the session gives no page. A provider
     * whose sessions run no browser, or that offers none, has nothing to catch.
     *
     * @throws Exception when a session fails where it should not
     */
    @Test
    @Timeout(120)
    public void thatASessionCatchesItsRedirectBeforeTheBrowserSendsIt() throws Exception {
        Optional<Map<String, Object>> options = sessionOptions(site);
        if (sessionsTypeNothing().isPresent() || options.isEmpty()) {
            return;
        }
        SessionRedirect redirect = new SessionRedirect(site.url("/session/callback"), ContractSite.SESSION_STATE);
        Fetcher fetcher = provider().open(context());
        try (Session session = fetcher.session(new SessionRequest(site.url("/session/issuer"), options.get(),
                redirect))) {
            session.click("#approve");
            URI caught = session.waitForRedirect(Duration.ofSeconds(30)).orElseThrow();
            assertTrue(redirect.isIt(caught), "the redirect with the request's state is caught");
            assertTrue(caught.getRawQuery().contains("code=contract-code"));
            assertThrows(IOException.class, session::page, "a session that catches a redirect returns no page");
        } finally {
            fetcher.close();
        }
        assertTrue(site.received().stream().noneMatch(request -> request.path().equals("/session/callback")),
                "the code never leaves the browser");
    }

    // a secret in native memory, given on the thread that made it, which counts its reads and the questions of where it
    // may go
    private static final class ContractSecret implements SecretInput, AutoCloseable {

        private final Arena arena = Arena.ofConfined();
        private final MemorySegment bytes;
        private final Predicate<URI> origins;
        private final Thread owner = Thread.currentThread();
        private int reads;
        private int asked;
        private boolean elsewhere;

        ContractSecret(String value, Predicate<URI> origins) {
            byte[] text = value.getBytes(StandardCharsets.UTF_8);
            this.bytes = arena.allocate(text.length);
            MemorySegment.copy(MemorySegment.ofArray(text), 0, bytes, 0, text.length);
            this.origins = origins;
        }

        @Override
        public long length() {
            return bytes.byteSize();
        }

        @Override
        public <R> R withSegment(long workspace, Use<R> action) throws IOException {
            reads++;
            elsewhere |= Thread.currentThread() != owner;
            try (Arena call = Arena.ofConfined()) {
                MemorySegment space = call.allocate(workspace);
                try {
                    return action.apply(bytes.asReadOnly(), space);
                } finally {
                    space.fill((byte) 0);
                }
            }
        }

        @Override
        public boolean mayGoTo(URI origin) {
            asked++;
            return origins.test(origin);
        }

        int reads() {
            return reads;
        }

        int asked() {
            return asked;
        }

        boolean onItsThread() {
            return !elsewhere;
        }

        @Override
        public void close() {
            bytes.fill((byte) 0);
            arena.close();
        }
    }

    private static String contentType(Map<String, List<String>> headers) {
        return headers.entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase("Content-Type"))
                .flatMap(header -> header.getValue().stream()).findFirst().orElse(null);
    }

    // dc's host limiter as the contract plays it: each request of a fetcher's own is kept, and admitted at once, or
    // refused
    private static final class Admissions implements RequestAdmission {

        private final boolean refusing;
        private final List<Asked> asked = new CopyOnWriteArrayList<>();

        Admissions(boolean refusing) {
            this.refusing = refusing;
        }

        @Override
        public AdmittedRequest admit(FetchRequest page, URI url, String method, Duration within)
                throws AdmissionRefusedException {
            Asked request = new Asked(page, url);
            asked.add(request);
            if (refusing) {
                throw new AdmissionRefusedException(AdmissionRefusedException.Reason.LATE, "The contract refuses it");
            }
            return request;
        }

        List<Asked> asked() {
            return List.copyOf(asked);
        }
    }

    // a request of a fetcher's own, admitted or refused, with its answer's status once told: -1 while none is, 0 when
    // its connection failed or it was given up
    private static final class Asked implements AdmittedRequest {

        private final FetchRequest page;
        private final URI url;
        private volatile int status = -1;

        Asked(FetchRequest page, URI url) {
            this.page = page;
            this.url = url;
        }

        FetchRequest page() {
            return page;
        }

        URI url() {
            return url;
        }

        int status() {
            return status;
        }

        @Override
        public boolean readsBody() {
            return false;
        }

        @Override
        public synchronized boolean answered(int status, Map<String, List<String>> headers, byte[] body) {
            if (this.status < 0) {
                this.status = status;
            }
            return true;
        }

        @Override
        public synchronized void failed() {
            close();
        }

        @Override
        public synchronized void close() {
            if (status < 0) {
                status = 0;
            }
        }
    }
}
