package io.descoped.dc.integration.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.fetch.browser.simulator.ScriptedChromium;
import io.descoped.dc.fetch.browser.simulator.ScriptedChromium.Cookie;
import io.descoped.dc.test.fetch.ScriptedFetcher;
import io.descoped.dc.testkit.heap.HeapCanary;
import io.descoped.dc.testkit.simulator.SimulatedSite;
import io.descoped.dc.testkit.simulator.SimulatedSite.Page;
import io.descoped.dc.test.source.Sites;
import io.descoped.dc.testkit.simulator.SourceHost;
import io.descoped.dc.testkit.stream.StreamSnapshot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A journey runs in a browser session of the fetcher {@code browser} with {@code engine = 'chromium'}, against the
 * scripted Chromium of the tests ({@link ScriptedChromium}, no container), and its login's session reaches the source
 * through dc's own requests, which the simulated site answers. What a caller sees: the stream, the requests the site
 * got and what they carried, what the browser was asked, and how the run ended.
 */
@Timeout(120)
class JourneyRunTest {

    static final String SITE = "https://www.bank.test";
    static final String TOPIC = "bank";

    static final String LOGIN = """
            <html><body><form>
              <select id="account"><option value="checking">Checking</option><option value="savings">Savings</option></select>
              <input id="pw" type="password">
              <button type="submit">Log in</button>
            </form></body></html>""";
    static final String APPROVE = "<html><body><p>Approve the login in your app</p></body></html>";
    static final String OVERVIEW = """
            <html><body><main>
              <div class="account"><span class="number">1001</span><span class="balance">10</span></div>
              <div class="account"><span class="number">1002</span><span class="balance">20</span></div>
            </main></body></html>""";

    // a journey that stores the accounts on its page, each with its transactions, read with its session
    static final String ACCOUNTS = """
            specification BANK "Balances" {
              uses api 1, journey 1, auth 1, css 1, jq 1, browser 1
              topic "bank"
              source "https://www.bank.test"
              auth bank from login

              journey login "/login" {
                fetch with browser(engine = 'chromium')
                select css '#account' option "savings"
                click css 'button[type=submit]'
                wait for url "/overview" up to %s
                items css '.account' key css '.number' {
                  store item
                  call transactions(account = css '.number')
                }
              }

              get transactions(account) "/api/accounts/${account}/transactions" {
                auth bank
                store transactions
              }
            }
            """;

    // a journey that calls a feed of transactions, read with its session, a page at a time
    static final String FEED = """
            specification BANK "Transactions" {
              uses api 1, journey 1, auth 1, css 1, jq 1, browser 1
              topic "bank"
              source "https://www.bank.test"
              auth bank from login

              journey login "/login" {
                fetch with browser(engine = 'chromium')
                select css '#account' option "savings"
                click css 'button[type=submit]'
                wait for url "/overview" up to 10s
                call transactions()
              }

              feed transactions "/api/transactions?page=${page}" {
                auth bank
                start page = "1"
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next page = jq '.next'
              }
            }
            """;

    // a journey that types a secret, then logs in as the other journeys do
    static final String TYPES = """
            specification BANK "Balances" {
              uses api 1, journey 1, css 1, browser 1
              topic "bank"
              source "https://www.bank.test"

              journey login "/login" {
                fetch with browser(engine = 'chromium')
                type css '#pw' from secret 'bank.pw'
                %s
                items css '.account' key css '.number' {
                  store item
                }
              }
            }
            """;

    // the steps after the type: a login that ends on another page
    static final String LOGS_IN = """
            click css 'button[type=submit]'
                wait for url "/overview" up to 10s""";

    static final String PASSWORD = "pw-of-the-test \"quoted\" \\ and\ttabbed";

    // the site, on a host of the test's own, closed after it
    final SimulatedSite site = new SimulatedSite();
    @AutoClose
    final SourceHost siteHost = Sites.serve(site);

    @TempDir
    Path folder;

    private ScriptedChromium chromium;

    @BeforeEach
    void start() {
        chromium = ScriptedChromium.start();
        // the person chooses the account and logs in; the bank asks for an approval in the app, which the person
        // gives after a while; the browser holds a cookie of the bank, one of its parent domain and one of an
        // identity provider, which is none of the login's origins
        chromium.serve(ScriptedChromium.Page.of(SITE + "/login", LOGIN)
                        .onClick("button[type=submit]", "/approve"))
                .serve(ScriptedChromium.Page.of(SITE + "/approve", APPROVE)
                        .cookie(Cookie.of("idp", "idp-value", "idp.test"))
                        .movesAfter(Duration.ofMillis(300), "/overview"))
                .serve(ScriptedChromium.Page.of(SITE + "/overview", OVERVIEW)
                        .cookie(Cookie.of("session", "s3cr3t", "www.bank.test"))
                        .cookie(new Cookie("lang", "nb", ".bank.test", "/", false, false, -1)));
    }

    @AfterEach
    void stop() {
        chromium.close();
    }

    // the configuration of a run: the rawdata store in memory, encrypted, the site on the test's host, the scripted
    // Chromium and the origins the operator allows
    private Map<String, String> configuration() throws IOException {
        Path secrets = folder.resolve("encryption.secrets");
        Files.writeString(secrets, "content.key=AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=\n",
                StandardCharsets.UTF_8);
        Map<String, String> configuration = new LinkedHashMap<>();
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.content.rawdata.encryption.secrets.provider", "safe-configuration");
        configuration.put("data.collector.content.rawdata.encryption.secrets.property-resource-path", secrets.toString());
        configuration.put("data.collector.content.rawdata.encryption.keys", "content.key");
        configuration.put("data.collector.http.host-mapping", Sites.mapping(siteHost, SITE));
        configuration.put("data.collector.http.request-timeout", "PT5S");
        configuration.put("data.collector.browser.chromium.endpoints", chromium.endpoint().toString());
        configuration.put("data.collector.browser.chromium.egress-proxy", "http://egress.test:3128");
        configuration.put("data.collector.journey.allowed-origins", SITE);
        return configuration;
    }

    // the configuration of a run that types: the secret in a mounted folder of its own, bound to the site's origin
    private Map<String, String> typing() throws IOException {
        Path secrets = Files.createDirectories(folder.resolve("typed"));
        Files.writeString(secrets.resolve("bank.pw"), PASSWORD, StandardCharsets.UTF_8);
        Map<String, String> configuration = configuration();
        configuration.put("data.collector.secrets.provider", "mounted");
        configuration.put("data.collector.secrets.mounted.directory", secrets.toString());
        configuration.put("data.collector.credentials.bank.pw.origins", SITE);
        return configuration;
    }

    private static void run(String text, Map<String, String> configuration, ContentStore store) {
        Worker.newBuilder()
                .specification(SpecificationCase.read(text))
                .configuration(configuration)
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .readAhead(0)
                .build()
                .run();
    }

    // the positions of the topic, in the order of the stream
    private static List<String> positions(ContentStore store) throws InterruptedException {
        return StreamSnapshot.read(store, TOPIC).lines().filter(line -> line.startsWith("position "))
                .map(line -> line.substring("position ".length())).toList();
    }

    // the messages of a failure and its causes, one line
    private static String messages(Throwable failure) {
        StringBuilder text = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            text.append(cause.getMessage()).append(" | ");
        }
        return text.toString();
    }

    @Test
    void aJourneyLogsInInTheBrowserAndItsSessionReadsTheSource() throws Exception {
        site.page(SITE + "/api/accounts/1001/transactions", Page.of("application/json",
                        "[{\"id\": \"t1\"}, {\"id\": \"t2\"}]".getBytes(StandardCharsets.UTF_8)))
                .page(SITE + "/api/accounts/1002/transactions", Page.of("application/json",
                        "[{\"id\": \"t3\"}]".getBytes(StandardCharsets.UTF_8)));
        Map<String, String> configuration = configuration();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            run(ACCOUNTS.formatted("10s"), configuration, store);
            String stream = StreamSnapshot.read(store, TOPIC);
            assertEquals(List.of("1001", "1002"), positions(store), "the accounts of the page, in its order");
            assertEquals(2, stream.lines().filter(line -> line.startsWith("  content transactions ")).count(),
                    "each account with its transactions: " + stream);
        }
        assertEquals(List.of("#account=savings"), chromium.chosen());
        assertEquals(List.of("button[type=submit]"), chromium.clicked());
        assertEquals(List.of(SITE + "/login", SITE + "/approve", SITE + "/overview"), chromium.opened(),
                "the journey's URL, the click's, and where the page moved once the person approved");
        assertEquals(1, chromium.closes(), "the browser is closed once the journey's page and cookies are read");
        assertEquals("http://egress.test:3128", chromium.proxy());
        assertTrue(chromium.userAgent().contains("data-collector"), "the browser says it is Chromium, and dc says"
                + " it is dc: " + chromium.userAgent());
        // nothing the browser reports of its own accord is asked for
        assertEquals(Set.of(), chromium.commands().stream().filter(method -> method.endsWith(".enable"))
                .collect(Collectors.toSet()));

        List<SimulatedSite.Request> received = site.received();
        assertEquals(List.of("GET " + SITE + "/api/accounts/1001/transactions",
                "GET " + SITE + "/api/accounts/1002/transactions"), received.stream()
                .map(request -> request.method() + " " + request.url()).sorted().toList());
        for (SimulatedSite.Request request : received) {
            // the bank's cookie and its domain's, never the identity provider's
            assertEquals("session=s3cr3t; lang=nb", request.header("cookie"), request::toString);
        }
    }

    @Test
    void aWaitThePageDoesNotMatchWithinItsBoundFailsTheRun() throws Exception {
        Map<String, String> configuration = configuration();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            String text = ACCOUNTS.replace("wait for url \"/overview\"", "wait for url \"/never\"").formatted("1s");
            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(text, configuration, store));
            assertTrue(messages(failure).contains("journey.timeout"), messages(failure));
            assertEquals(List.of(), positions(store));
        }
        assertEquals(1, chromium.closes(), "the browser is closed however the journey ends");
        assertEquals(List.of(), site.requests());
    }

    // a journey whose browser ends on a page of another origin than the journey's, with a ticket in its path and its
    // query, stores that page's URL by its origin alone, as a redirect of a request to another origin is stored
    @Test
    void aPageAtAnotherOriginIsStoredByItsOriginAlone() throws Exception {
        String portal = "https://portal.test";
        String ended = portal + "/overview/ticket-in-the-path-5e2b?ticket=ticket-in-the-query-8a4c";
        chromium.serve(ScriptedChromium.Page.of(SITE + "/login", LOGIN).onClick("button[type=submit]", ended))
                .serve(ScriptedChromium.Page.of(ended, OVERVIEW));
        Map<String, String> configuration = configuration();
        configuration.put("data.collector.journey.allowed-origins", SITE + ", " + portal);
        // the journey gives no login its session and types nothing: its topic need not be encrypted, and the
        // snapshot reads the manifest
        configuration.keySet().removeIf(key -> key.startsWith("data.collector.content.rawdata.encryption."));
        String text = """
                specification BANK "Balances" {
                  uses api 1, journey 1, css 1, browser 1
                  topic "bank"
                  source "https://www.bank.test"

                  journey login "/login" {
                    fetch with browser(engine = 'chromium')
                    click css 'button[type=submit]'
                    wait for url "https://portal.test/overview" up to 10s
                    items css '.account' key css '.number' {
                      store item
                    }
                  }
                }
                """;
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            run(text, configuration, store);
            assertEquals(List.of("1001", "1002"), positions(store));
            String stream = StreamSnapshot.read(store, TOPIC);
            assertTrue(stream.contains(portal + "/****"), stream);
            assertFalse(stream.contains("ticket-in-the-path-5e2b") || stream.contains("ticket-in-the-query-8a4c"),
                    stream);
        }
        assertEquals(List.of(SITE + "/login", ended), chromium.opened());
    }

    // a stop while the journey waits for the person ends the wait, and closes the browser
    @Test
    void aStopWhileAJourneyWaitsClosesTheBrowser() throws Exception {
        Map<String, String> configuration = configuration();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            Worker worker = Worker.newBuilder()
                    .specification(SpecificationCase.read(ACCOUNTS
                            .replace("wait for url \"/overview\"", "wait for url \"/never\"").formatted("10m")))
                    .configuration(configuration)
                    .contentStore(store)
                    .keepContentStoreOpenOnWorkerCompletion(true)
                    .build();
            CompletableFuture<Void> running = worker.runAsync();
            long until = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (!chromium.opened().contains(SITE + "/overview") && System.nanoTime() - until < 0) {
                Thread.sleep(20);
            }
            assertTrue(chromium.opened().contains(SITE + "/overview"), "the journey waits");
            worker.terminate();
            assertThrows(Exception.class, () -> running.get(30, TimeUnit.SECONDS));
            assertEquals(List.of(), positions(store));
        }
        assertEquals(1, chromium.closes(), "the browser is closed when the run stops");
    }

    @Test
    void theOriginsAJourneyOpensAreTheOperatorsAndItsTopicIsEncrypted() throws Exception {
        Map<String, String> none = configuration();
        none.remove("data.collector.journey.allowed-origins");
        Map<String, String> other = configuration();
        other.put("data.collector.journey.allowed-origins", "https://elsewhere.test");
        Map<String, String> plain = configuration();
        plain.keySet().removeIf(key -> key.startsWith("data.collector.content.rawdata.encryption."));
        String text = ACCOUNTS.formatted("10s");
        for (Map.Entry<Map<String, String>, String> refused : List.of(Map.entry(none, "journey.origin-not-allowed"),
                Map.entry(other, "journey.origin-not-allowed"), Map.entry(plain, "journey.not-encrypted"))) {
            Map<String, String> given = refused.getKey();
            try (ContentStore store = ContentStoreProvider.open("rawdata", given)) {
                RuntimeException failure = assertThrows(RuntimeException.class, () -> run(text, given, store));
                assertTrue(messages(failure).contains(refused.getValue()), messages(failure));
            }
        }
        assertEquals(List.of(), chromium.commands(), "a refused run opens no browser");
        assertEquals(List.of(), site.requests());
    }

    // a session that ends ends the run: its login is not run again, as a person may be needed; a later run, with a
    // person again, resumes the feed from its last complete page
    @Test
    void aSessionThatEndsEndsTheRunAndALaterRunResumes() throws Exception {
        site.page(SITE + "/api/transactions?page=1", json("{\"items\": [{\"id\": \"a\"}, {\"id\":"
                        + " \"b\"}], \"next\": \"2\"}"))
                .page(SITE + "/api/transactions?page=2", Page.status(401), json("{\"items\": [{\"id\": \"c\"}],"
                        + " \"next\": \"3\"}"))
                .page(SITE + "/api/transactions?page=3", json("{\"items\": [], \"next\": null}"));
        Map<String, String> configuration = configuration();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(FEED, configuration, store));
            assertTrue(messages(failure).contains("login.expired"), messages(failure));
            assertEquals(List.of("a", "b"), positions(store));
            assertEquals(1, chromium.closes());

            run(FEED, configuration, store);
            assertEquals(List.of("a", "b", "c"), positions(store), "each position once, in the source's order");
        }
        assertEquals(2, chromium.closes(), "each run opened a fresh browser, and closed it");
        List<String> requests = new ArrayList<>(site.requests());
        assertEquals(List.of("GET " + SITE + "/api/transactions?page=1", "GET " + SITE + "/api/transactions?page=2",
                "GET " + SITE + "/api/transactions?page=2", "GET " + SITE + "/api/transactions?page=3"), requests,
                "the 401 is not tried again, and the later run starts at the page after the last complete one");
    }

    // the secret is read from the worker's secrets provider and typed into the login page, which may have it; the run
    // goes on as a journey without it does
    @Test
    void aJourneyTypesASecretIntoThePageOfItsOrigin() throws Exception {
        Map<String, String> configuration = typing();
        assertEquals(List.of(), SpecificationCheck.of(SpecificationCase.read(TYPES.formatted(LOGS_IN))).diagnostics(),
                "a type is checked as any step is");
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            run(TYPES.formatted(LOGS_IN), configuration, store);
            assertEquals(List.of("1001", "1002"), positions(store));
        }
        assertEquals(List.of("#pw=" + PASSWORD), chromium.typed(), "typed as it is, once, into its field");
        assertEquals(1, chromium.commands().stream().filter("Input.insertText"::equals).count());
        assertEquals(1, chromium.closes());
    }

    // a secret bound to no origin refuses the run before a browser is opened; one bound to another origin is not typed
    // into this one, and the run fails
    @Test
    void aSecretIsTypedOnlyIntoAPageOfAnOriginItIsBoundTo() throws Exception {
        String text = TYPES.formatted(LOGS_IN);
        Map<String, String> unbound = typing();
        unbound.remove("data.collector.credentials.bank.pw.origins");
        Map<String, String> elsewhere = typing();
        elsewhere.put("data.collector.credentials.bank.pw.origins", "https://elsewhere.test");
        try (ContentStore store = ContentStoreProvider.open("rawdata", unbound)) {
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> run(text, unbound, store));
            assertTrue(messages(failure).contains("bound to no origin"), messages(failure));
        }
        assertEquals(List.of(), chromium.commands(), "a refused run opens no browser");

        try (ContentStore store = ContentStoreProvider.open("rawdata", elsewhere)) {
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> run(text, elsewhere, store));
            assertTrue(messages(failure).contains("may not go"), messages(failure));
            assertFalse(messages(failure).contains(PASSWORD));
            assertEquals(List.of(), positions(store));
        }
        assertEquals(List.of(), chromium.typed());
        assertEquals(1, chromium.closes(), "the browser is closed however the journey ends");
    }

    // a page that copies what is typed into it is not read, even after a wait on it matched: the journey must end on
    // another document
    @Test
    void thePageASecretWasTypedIntoIsNotRead() throws Exception {
        chromium.serve(ScriptedChromium.Page.of(SITE + "/login", LOGIN).leaksWhatIsTyped()
                .onClick("button[type=submit]", "/approve"));
        String text = TYPES.formatted("wait for css '#copy' up to 10s");
        Map<String, String> configuration = typing();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(text, configuration, store));
            assertTrue(messages(failure).contains("typed into"), messages(failure));
            assertFalse(messages(failure).contains(PASSWORD));
            assertEquals(List.of(), positions(store));
        }
        assertEquals(List.of("#pw=" + PASSWORD), chromium.typed());
    }

    // a page that moves the focus, or opens another document, between the check and the typing gets the secret, as the
    // browser types into what has the focus; the check after the typing finds the change and fails the run, and
    // nothing of the page is stored
    @Test
    void aPageThatChangesWhileASecretIsTypedFailsTheRun() throws Exception {
        String text = TYPES.formatted(LOGS_IN);
        Map<String, String> configuration = typing();
        chromium.serve(ScriptedChromium.Page.of(SITE + "/login", LOGIN).movesFocusTo("#other")
                .onClick("button[type=submit]", "/approve"));
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> run(text, configuration, store));
            assertTrue(messages(failure).contains("changed while a secret was typed"), messages(failure));
            assertFalse(messages(failure).contains(PASSWORD));
            assertEquals(List.of(), positions(store));
        }
        assertEquals(List.of("#other=" + PASSWORD), chromium.typed(), "the field the page moved the focus to");
        assertEquals(List.of(), chromium.clicked(), "the steps after the type do not run");

        chromium.serve(ScriptedChromium.Page.of(SITE + "/login", LOGIN).opensOnFocus("/trap")
                .onClick("button[type=submit]", "/approve"))
                .serve(ScriptedChromium.Page.of(SITE + "/trap", "<html><body><input id=\"trap\"></body></html>"));
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> run(text, configuration, store));
            assertTrue(messages(failure).contains("changed while a secret was typed"), messages(failure));
            assertEquals(List.of(), positions(store));
        }
        assertEquals(List.of("#other=" + PASSWORD, "#trap=" + PASSWORD), chromium.typed(),
                "the field of the document the page opened");
        assertEquals(2, chromium.closes());
    }

    // the secret, read by the worker's secrets provider from its file, typed into a page that copies it, is on no part
    // of the heap of the worker's JVM: the journey runs in a JVM of its own, which dumps its heap at the end
    @Test
    void aTypedSecretIsNotOnTheHeapOfTheWorker() throws Exception {
        chromium.serve(ScriptedChromium.Page.of(SITE + "/login", LOGIN).leaksWhatIsTyped()
                .onClick("button[type=submit]", "/approve"));
        Path secrets = Files.createDirectories(folder.resolve("canary"));
        HeapCanary canary = HeapCanary.create(secrets, "bank.pw");
        Map<String, String> configuration = configuration();
        configuration.put("data.collector.secrets.provider", "mounted");
        configuration.put("data.collector.secrets.mounted.directory", secrets.toString());
        configuration.put("data.collector.credentials.bank.pw.origins", SITE);
        Path file = folder.resolve("worker.properties");
        Properties properties = new Properties();
        properties.putAll(configuration);
        try (var out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            properties.store(out, null);
        }
        Path text = Files.writeString(folder.resolve("bank.dc"), TYPES.formatted(LOGS_IN), StandardCharsets.UTF_8);
        canary.run(JourneyTypingSubject.class, file.toString(), text.toString()).assertClean();
        assertEquals(List.of("#pw=" + canary.value()), chromium.typed(), "the worker read the secret and typed it");
    }

    // a journey whose steps end before the person logged in leaves its login no cookie: the run fails at the end of
    // the steps, with its own code, and reads nothing of the source
    @Test
    void aJourneyThatLeavesItsLoginNoCookieFailsAtTheEndOfItsSteps() throws Exception {
        chromium.serve(ScriptedChromium.Page.of(SITE + "/overview", OVERVIEW));
        Map<String, String> configuration = configuration();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            String text = ACCOUNTS.formatted("10s");
            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(text, configuration, store));
            assertTrue(messages(failure).contains("journey.no-session: The journey login ended its steps in the"
                    + " browser, and left the login 'bank' no cookie for its origins"), messages(failure));
            assertFalse(messages(failure).contains("login.expired"), messages(failure));
            assertEquals(List.of(), positions(store));
        }
        assertEquals(1, chromium.closes());
        assertEquals(List.of(), site.requests());
    }

    // a session that opens after the journey gave its opening up is closed as it comes: the test fetcher opens it
    // after the opening's deadline and the while the journey's end waits for its thread; the moment between a session
    // made and its opening's end cannot be hit from outside, and is held the same way, as the session is held before
    // the opening ends
    @Test
    void aSessionThatOpensAfterItsOpeningWasGivenUpIsClosed() throws Exception {
        String journal = "journey-run-" + UUID.randomUUID();
        Map<String, String> configuration = configuration();
        configuration.put("data.collector.http.request-timeout", "PT1S");
        configuration.put(ScriptedFetcher.JOURNAL_KEY, journal);
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            String text = scripted("delay = 6000, stubborn = true");
            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(text, configuration, store));
            assertTrue(messages(failure).contains("journey.timeout: The opening of its session of the journey login"
                    + " did not end within PT2S"), messages(failure));
            assertEquals(0, ScriptedFetcher.journal(journal).sessions(), "the session is not open yet");
        }
        long until = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (ScriptedFetcher.journal(journal).sessionCloses() == 0 && System.nanoTime() - until < 0) {
            Thread.sleep(20);
        }
        assertEquals(1, ScriptedFetcher.journal(journal).sessions());
        assertEquals(1, ScriptedFetcher.journal(journal).sessionCloses(), "the late session is closed");
        assertEquals(List.of(), site.requests());
    }

    // a page given as a file that a later failure keeps from being read is deleted with the session's close
    @Test
    void aPageAFailureKeepsFromBeingReadIsDeleted() throws Exception {
        String journal = "journey-run-" + UUID.randomUUID();
        Path pages = Files.createDirectory(folder.resolve("pages"));
        Map<String, String> configuration = configuration();
        configuration.put(ScriptedFetcher.JOURNAL_KEY, journal);
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            String text = scripted("file = true, folder = '" + pages + "', cookiesFail = true");
            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(text, configuration, store));
            assertTrue(messages(failure).contains("The reading of its cookies of the journey login failed"),
                    messages(failure));
            assertEquals(List.of(), positions(store));
        }
        assertEquals(1, ScriptedFetcher.journal(journal).files().size(), "the page was given as a file");
        try (var left = Files.list(pages)) {
            assertEquals(List.of(), left.toList(), "the page's file is deleted");
        }
        assertEquals(1, ScriptedFetcher.journal(journal).sessionCloses());
    }

    // the message of another library's exception may hold a typed value, a URL's query or a part of the page: the run's
    // failure, which GET /health and the server's log print whole, tells the class of the session's failure and keeps
    // neither its message nor the exception as a cause
    @Test
    void theMessageOfASessionsFailureIsNotInTheRunsFailure() throws Exception {
        String marker = "MARKER-" + UUID.randomUUID();
        Map<String, String> configuration = configuration();
        configuration.put(ScriptedFetcher.JOURNAL_KEY, "journey-run-" + UUID.randomUUID());
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            String text = scripted("breaks = '" + marker + "'");
            RuntimeException failure = assertThrows(RuntimeException.class, () -> run(text, configuration, store));
            StringWriter trace = new StringWriter();
            failure.printStackTrace(new PrintWriter(trace));
            assertFalse(trace.toString().contains(marker), trace.toString());
            assertTrue(trace.toString().contains("The reading of its page of the journey login failed with"
                    + " java.lang.IllegalStateException"), trace.toString());
        }
    }

    // the journey of the accounts, through the test fetcher with options
    private static String scripted(String options) {
        return ACCOUNTS.formatted("10s").replace("browser 1", "scripted 1")
                .replace("fetch with browser(engine = 'chromium')", "fetch with scripted(" + options + ")");
    }

    private static Page json(String json) {
        return Page.of("application/json", json.getBytes(StandardCharsets.UTF_8));
    }
}
