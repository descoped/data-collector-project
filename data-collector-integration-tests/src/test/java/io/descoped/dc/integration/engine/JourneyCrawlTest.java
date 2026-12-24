package io.descoped.dc.integration.engine;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.plan.Diagnostic;
import io.descoped.dc.core.executor.ProbeRefusedException;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.fetch.browser.simulator.ScriptedChromium;
import io.descoped.dc.fetch.browser.simulator.ScriptedChromium.Cookie;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A crawl beside a browser journey that logs in for it: the journey, the start, runs in the scripted Chromium of the
 * tests ({@link ScriptedChromium}) and writes nothing; its login's session is the crawl's, whose requests the
 * simulated site answers. What a caller sees: the stream, the requests the site got and what they carried, what the
 * browser was asked, and how a run after an ended crawl runs the journey again.
 */
@Timeout(120)
class JourneyCrawlTest {

    static final String SITE = "https://www.bank.test";
    static final String TOPIC = "bank";

    static final String LOGIN = """
            <html><body><form><button type="submit">Log in</button></form></body></html>""";
    static final String OVERVIEW = "<html><body><p>Welcome</p></body></html>";

    // the journey logs in; the crawl reads the statements with its session
    static final String STATEMENTS = """
            specification BANK "Statements" {
              uses api 1, crawl 1, journey 1, auth 1, css 1, browser 1
              topic "bank"
              source "https://www.bank.test"
              auth bank from login

              journey login "/login" {
                fetch with browser(engine = 'chromium')
                click css 'button[type=submit]'
                wait for url "/overview" up to 10s
              }

              crawl statements "/statements/" {
                auth bank
                within "/statements/"
                follow links to depth 1
              }
            }
            """;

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
        chromium.serve(ScriptedChromium.Page.of(SITE + "/login", LOGIN).onClick("button[type=submit]", "/overview"))
                .serve(ScriptedChromium.Page.of(SITE + "/overview", OVERVIEW)
                        .cookie(Cookie.of("session", "s3cr3t", "www.bank.test"))
                        .cookie(Cookie.of("idp", "idp-value", "idp.test")));
        site
                .page(SITE + "/statements/", html("""
                        <html><body>
                          <a href="/statements/2026-11.html">November</a>
                          <a href="/statements/2026-10.html">October</a>
                          <a href="/elsewhere.html">Elsewhere</a>
                        </body></html>"""))
                .page(SITE + "/statements/2026-11.html", html("<html><body><p>November</p></body></html>"))
                .page(SITE + "/statements/2026-10.html", html("<html><body><p>October</p></body></html>"));
    }

    @AfterEach
    void stop() {
        chromium.close();
    }

    private static Page html(String text) {
        return Page.of("text/html", text.getBytes(StandardCharsets.UTF_8));
    }

    // the rawdata store in memory, encrypted, since the journey gives a login its session; the site on the test's
    // host, the scripted Chromium and the origins the operator allows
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

    private static void run(Map<String, String> configuration, ContentStore store) {
        Worker.newBuilder()
                .specification(SpecificationCase.read(STATEMENTS))
                .configuration(configuration)
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .build()
                .run();
    }

    private static List<String> positions(ContentStore store) throws InterruptedException {
        return StreamSnapshot.read(store, TOPIC).lines().filter(line -> line.startsWith("position "))
                .map(line -> line.substring("position ".length())).toList();
    }

    // the journey logs in and writes nothing; the crawl reads the statements in its scope with the session, each
    // request with the bank's cookie alone, robots.txt too; a run after the crawl ended runs the journey again, and
    // the crawl, which ended, asks nothing
    @Test
    void aCrawlReadsTheSiteWithTheSessionOfTheJourneyBesideIt() throws Exception {
        Map<String, String> configuration = configuration();
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            run(configuration, store);
            // a crawl's position is a hash of its URL
            assertEquals(3, positions(store).size(), "the crawl's three entries, the journey's none");
            List<SimulatedSite.Request> received = site.received();
            assertEquals(List.of("/robots.txt", "/statements/", "/statements/2026-10.html",
                    "/statements/2026-11.html"), received.stream()
                    .map(request -> request.url().substring(SITE.length())).sorted().toList());
            for (SimulatedSite.Request request : received) {
                assertEquals("session=s3cr3t", request.header("cookie"), request::toString);
            }

            run(configuration, store);
            assertEquals(3, positions(store).size(), "the ended crawl writes nothing again");
            assertEquals(received.size(), site.received().size(), "the ended crawl asks nothing");
        }
        assertEquals(List.of(SITE + "/login", SITE + "/overview", SITE + "/login", SITE + "/overview"),
                chromium.opened(), "each run runs the journey");
        assertEquals(2, chromium.closes());
        assertFalse(site.received().stream().anyMatch(request -> request.url().contains("elsewhere")),
                "a link outside the scope is not followed");
    }

    // a probe runs no journey, so the crawl's login has no session: refused with the reason, before anything is sent
    @Test
    void aProbeOfTheCrawlIsRefusedSinceItRunsNoJourney() {
        try (SpecificationCase probing = SpecificationCase.open()) {
            ProbeRefusedException refused = assertThrows(ProbeRefusedException.class,
                    () -> probing.probe(STATEMENTS, "statements"));
            assertEquals("The login 'bank' of the function 'statements' gets its session from the journey 'login': a probe"
                    + " runs no journey", refused.getMessage());
        }
        assertEquals(List.of(), site.received());
    }

    // the journey may stand beside the crawl only when it is the start, has no steps on its page, and gives the
    // crawl's login its session: a journey that stores, or a crawl without its login, is refused
    @Test
    void onlyAJourneyThatLogsInForTheCrawlStandsBesideIt() {
        assertEquals(List.of(), errors(STATEMENTS));
        assertEquals(List.of("crawl.not-alone statements"), errors(STATEMENTS.replace(
                "wait for url \"/overview\" up to 10s", """
                wait for url "/overview" up to 10s
                    items css '.a' key css '.b' {
                      store a
                    }""")));
        assertEquals(List.of("crawl.not-alone statements"), errors(STATEMENTS.replace("    auth bank\n", "")));
    }

    // the crawl beside its journey is checked as any crawl is: a fetcher beside its login is refused, a region that does
    // not compile is a syntax error, and a name that nothing sets is unset, each before anything is sent
    @Test
    void theCrawlBesideItsJourneyIsCompiledAsAnyCrawlIs() {
        assertEquals(List.of("fetch.credentials statements"), errors(STATEMENTS.replace(
                "    within \"/statements/\"\n", "    fetch with browser()\n    within \"/statements/\"\n")));
        assertEquals(List.of("query.syntax statements:follow:region"), errors(STATEMENTS.replace("follow links to depth 1",
                "follow links in css 'a[' to depth 1")));
        assertEquals(List.of("variable.unset statements:within[0]"), errors(STATEMENTS.replace("within \"/statements/\"",
                "within \"/statements/${missing}\"")));
    }

    private static List<String> errors(String text) {
        return SpecificationCheck.of(SpecificationCase.read(text)).diagnostics().stream()
                .filter(diagnostic -> diagnostic.severity() == Diagnostic.Severity.ERROR)
                .map(diagnostic -> diagnostic.code() + " " + diagnostic.address()).toList();
    }
}
