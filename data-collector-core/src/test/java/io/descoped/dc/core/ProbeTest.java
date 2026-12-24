package io.descoped.dc.core;

import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.core.executor.Probe;
import io.descoped.dc.core.executor.ProbeRefusedException;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Probed;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Hold;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The probe of one function ({@link Probe}): the one request of a request function, or of a feed's first page, sent
 * to the source as a run sends it, with no step run and nothing stored. What it sends is what a run sends first; what
 * it cannot do it refuses with a message, or tells as its failure.
 */
class ProbeTest {

    static final String SECRET = "s3cr3t-api-key";
    static final Duration WITHIN = Duration.ofSeconds(30);

    static final String PAGES = """
            specification PROBE "a probe" {
              uses api 1, jq 1
              topic "probe"
              source "https://source.test" {
                header accept = "application/json"
              }
              parameter size = 2

              feed page "/list?from=${from}&size=${size}" {
                start from = 1
                items jq '.items[]' key jq '.id' {
                  store item
                  call doc(id = jq '.id')
                }
                next from = jq '.next'
              }

              get doc(id) "/doc/${id}" {
                retry while 202 every 1s
                store document
              }
            }
            """;

    static final String LIST = """
            {"items": [{"id": "1"}, {"id": "2"}], "next": "3"}""";

    // a feed's start is a request: the probe sends it, as a run does, and then the page
    static final String STARTED = """
            specification STARTED "a feed whose start is a request" {
              uses api 1, jq 1
              topic "probe"
              source "https://source.test"

              feed page "/list?cursor=${cursor}" {
                start cursor = get "/cursor" jq '.first'
                items jq '.items[]' key jq '.id' {
                  store item
                }
                next cursor = jq '.next'
              }
            }
            """;

    static final String LOGIN = """
            specification LOGIN "a probe with a login and a secret" {
              uses api 1, auth 1, jq 1
              topic "probe"
              source "https://source.test"
              parameter apiKey = secret 'k'

              auth api {
                post "/token" {
                  body form "grant_type=client"
                  next token = jq '.access_token'
                }
                header Authorization = "Bearer ${token}"
              }

              get page "/page" {
                auth api
                header X-Key = "${apiKey}"
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    static final String SITE = """
            specification SITE "a crawl" {
              uses api 1, crawl 1
              topic "site"
              source "https://source.test"

              crawl site "/docs/" {
                within "/docs/"
                sitemaps from robots
                follow links to depth 1
                keep html
              }
            }
            """;

    static final String PAGE = "<html><body><a href=\"/docs/a\">a</a></body></html>";

    @TempDir
    Path directory;

    static void assertNothingLeft(EngineCase engineCase, String topic) throws InterruptedException {
        assertEquals(List.of(), engineCase.positions(topic), "a probe stores nothing");
        assertEquals(0, HostLimiters.shared().openPasses(), "every place at a host is given back");
        assertEquals(List.of(), HostLimiters.shared().hosts().stream().filter(joined -> joined.runs() > 0).toList(),
                "the probe left its hosts");
    }

    // the first page of a feed, with its start's value and the specification's parameter: one request, the answer
    // whole, no step run on it (no call of doc), and nothing stored
    @Test
    @Timeout(120)
    void thatAFeedsFirstPageIsFetchedAndNothingElse() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(_ -> Answer.json(LIST).header("X-Total", "40"));

            Probed probed = engineCase.probe(PAGES, "page");

            assertNull(probed.failure(), probed::failure);
            assertEquals(List.of("GET /list?from=1&size=2"), engineCase.source().lines());
            assertEquals("GET", probed.method());
            assertEquals("https://source.test/list?from=1&size=2", probed.url());
            assertEquals(List.of("application/json"), probed.requestHeaders().get("accept"), probed.requestHeaders()::toString);
            assertEquals(200, probed.status());
            assertEquals("https://source.test/list?from=1&size=2", probed.finalUrl());
            assertEquals("application/json", probed.contentType());
            assertEquals(LIST, probed.text());
            assertEquals(List.of("40"), header(probed, "x-total"), probed.headers()::toString);
            assertNothingLeft(engineCase, "probe");
        }
    }

    static List<String> header(Probed probed, String name) {
        return probed.headers().entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase(name))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }

    // a paging value given as an argument is the page asked for; a function's own parameter is its argument
    @Test
    @Timeout(120)
    void thatArgumentsAreThePageAndTheParameters() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(_ -> Answer.json("{}"));

            assertNull(engineCase.probe(PAGES, "page", Map.of("from", 7), WITHIN).failure());
            Probed doc = engineCase.probe(PAGES, "doc", Map.of("id", "A-9"), WITHIN);

            assertNull(doc.failure(), doc::failure);
            assertEquals(List.of("GET /list?from=7&size=2", "GET /doc/A-9"), engineCase.source().lines());
            assertNothingLeft(engineCase, "probe");
        }
    }

    // the answer a retry while would wait out is given as it is: one request, not sent again
    @Test
    @Timeout(120)
    void thatARetryWhileIsNotFollowed() {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(_ -> Answer.json(202, "{\"state\": \"pending\"}"));

            Probed probed = engineCase.probe(PAGES, "doc", Map.of("id", "1"), WITHIN);

            assertNull(probed.failure(), probed::failure);
            assertEquals(202, probed.status());
            assertEquals(List.of("GET /doc/1"), engineCase.source().lines());
        }
    }

    // the start's request is sent first, as a run sends it, and its value is the page's
    @Test
    @Timeout(120)
    void thatAStartThatIsARequestIsSent() {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> Answer.json(request.path().equals("/cursor")
                    ? "{\"first\": \"c-1\"}" : LIST));

            Probed probed = engineCase.probe(STARTED, "page");

            assertNull(probed.failure(), probed::failure);
            assertEquals(List.of("GET /cursor", "GET /list?cursor=c-1"), engineCase.source().lines());
            assertEquals(LIST, probed.text());
        }
    }

    // the function's login runs, and a secret goes where it is bound: the request carries both, and the result shows
    // neither. After the probe a run of the same text works: the probe closed what it opened and holds nothing
    @Test
    @Timeout(120)
    void thatTheLoginRunsAndNoSecretIsShown() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.settings().secrets(directory, Map.of("k", SECRET)).bindOrigins("k", "https://source.test");
            engineCase.source().script(request -> Answer.json(request.path().equals("/token")
                    ? "{\"access_token\": \"tok-1\"}" : "{\"items\": [{\"id\": \"1\"}]}"));

            Probed probed = engineCase.probe(LOGIN, "page");

            assertNull(probed.failure(), probed::failure);
            assertEquals(List.of("POST /token", "GET /page"), engineCase.source().lines());
            assertEquals("Bearer tok-1", engineCase.source().requests().getLast().header("Authorization"));
            assertEquals(SECRET, engineCase.source().requests().getLast().header("X-Key"));
            String shown = probed.requestHeaders().toString() + probed.headers() + probed.url() + probed.finalUrl();
            assertFalse(shown.contains("tok-1"), shown);
            assertFalse(shown.contains(SECRET), shown);
            assertEquals(200, probed.status());
            assertNothingLeft(engineCase, "probe");

            Ending ending = engineCase.run(LOGIN);
            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("1"), engineCase.positions("probe"));
        }
    }

    // a secret bound to no origin refuses the probe before anything is sent, as it refuses a run
    @Test
    @Timeout(120)
    void thatAnUnboundSecretSendsNothing() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.settings().secrets(directory, Map.of("k", SECRET));
            engineCase.source().script(_ -> Answer.json("{}"));

            Probed probed = engineCase.probe(LOGIN, "page");

            assertNotNull(probed.failure());
            assertNull(probed.status());
            assertFalse(probed.failure().contains(SECRET), probed::failure);
            assertEquals(List.of(), engineCase.source().lines());
            assertNothingLeft(engineCase, "probe");
        }
    }

    // an answer the function does not accept is the probe's failure, after one attempt: nothing is tried again
    @Test
    @Timeout(120)
    void thatAnAnswerNotAcceptedIsTheFailureAfterOneAttempt() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(_ -> Answer.json(503, "{\"error\": \"busy\"}"));

            Probed probed = engineCase.probe(PAGES, "page");

            assertNotNull(probed.failure());
            assertTrue(probed.failure().contains("503"), probed::failure);
            assertNull(probed.status());
            assertNull(probed.body());
            assertEquals(List.of("GET /list?from=1&size=2"), engineCase.source().lines());
            assertNothingLeft(engineCase, "probe");
        }
    }

    // a source that does not answer in the time given ends the probe: it is stopped as a run is, and leaves its host
    @Test
    @Timeout(120)
    void thatTheTimeGivenEndsTheProbe() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(_ -> Answer.json(LIST));
            Hold hold = engineCase.source().hold("GET", "/list?from=1&size=2");

            Probed probed = engineCase.probe(PAGES, "page", Map.of(), Duration.ofMillis(500));

            assertTrue(hold.awaitArrived(10, TimeUnit.SECONDS), "the request was sent");
            assertNotNull(probed.failure());
            assertTrue(probed.failure().contains("probe.timeout"), probed::failure);
            assertNull(probed.status());
            engineCase.source().releaseAll();
            assertNothingLeft(engineCase, "probe");
        }
    }

    // a cause that dc did not write is told by its class: a message of the JDK may hold a value of the request
    @Test
    @Timeout(120)
    void thatACauseOfTheJdkIsToldByItsClass() {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(_ -> Answer.noAnswer());

            Probed probed = engineCase.probe(PAGES, "page");

            assertNotNull(probed.failure());
            assertTrue(probed.failure().contains("\ncaused by IOException"), probed::failure);
            assertFalse(probed.failure().contains("IOException:"), probed::failure);
        }
    }

    // the site of SITE: its robots.txt names a sitemap, which a probe does not read, and disallows a part of the scope
    static Answer site(String path) {
        return switch (path) {
            case "/robots.txt" -> Answer.text(200, """
                    User-agent: *
                    Disallow: /docs/private
                    Sitemap: https://source.test/sitemap.xml
                    """);
            case "/docs/", "/docs/a" -> Answer.text(200, PAGE).header("Content-Type", "text/html");
            default -> Answer.text(404, "none");
        };
    }

    // one entry of a crawl, its URL or the one given: robots.txt first, then the page; no sitemap, no link, no record
    @Test
    @Timeout(120)
    void thatOnePageOfACrawlIsFetchedAfterItsRobotsTxt() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> site(request.path()));

            Probed probed = engineCase.probe(SITE, "site");

            assertNull(probed.failure(), probed::failure);
            assertEquals(List.of("GET /robots.txt", "GET /docs/"), engineCase.source().lines());
            assertEquals("GET", probed.method());
            assertEquals("https://source.test/docs/", probed.url());
            assertEquals(200, probed.status());
            assertEquals(PAGE, probed.text());

            Probed other = engineCase.probe(SITE, "site", Map.of("url", "https://source.test/docs/a"), WITHIN);

            assertEquals("https://source.test/docs/a", other.url(), other::failure);
            assertEquals(404, engineCase.probe(SITE, "site", Map.of("url", "https://source.test/docs/gone"), WITHIN)
                    .status(), "an answer of the site, as in a run");
            assertNothingLeft(engineCase, "site");
        }
    }

    // what a run would not fetch, a probe does not: a URL outside the scope, one robots.txt disallows, and any when
    // robots.txt cannot be read
    @Test
    @Timeout(120)
    void thatAPageACrawlWouldNotFetchIsNotFetched() {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> site(request.path()));

            Probed outside = engineCase.probe(SITE, "site", Map.of("url", "https://source.test/about"), WITHIN);
            assertTrue(outside.failure().contains("crawl.out-of-scope"), outside::failure);
            assertEquals(List.of(), engineCase.source().lines());

            Probed disallowed = engineCase.probe(SITE, "site", Map.of("url", "https://source.test/docs/private/x"),
                    WITHIN);
            assertTrue(disallowed.failure().contains("crawl.disallowed"), disallowed::failure);
            assertEquals(List.of("GET /robots.txt"), engineCase.source().lines());
        }
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(_ -> Answer.text(503, "down"));

            Probed unreadable = engineCase.probe(SITE, "site");

            assertTrue(unreadable.failure().contains("cannot be read"), unreadable::failure);
            assertEquals(List.of("GET /robots.txt"), engineCase.source().lines());
        }
    }

    // what a probe cannot do is refused before anything is built or sent
    @Test
    @Timeout(120)
    void thatWhatCannotBeProbedIsRefused() {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(_ -> Answer.json("{}"));

            assertRefused(engineCase, PAGES, "nothing", Map.of(), "has no function 'nothing'");
            assertRefused(engineCase, PAGES, "doc", Map.of(), "takes the parameter id");
            assertRefused(engineCase, PAGES, "page", Map.of("other", "1"), "takes no parameter other");
            assertRefused(engineCase, SITE, "site", Map.of("depth", 1), "takes no parameter depth: it takes url");
            assertRefused(engineCase, """
                    specification EXPORT "a journey by requests" {
                      uses api 1, journey 1, jq 1
                      topic "export"
                      source "https://source.test"

                      journey export {
                        post "/exports" {
                          next job = jq '.id'
                        }
                        get "/exports/${job}" {
                          accept 200
                        }
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """, "export", Map.of(), "is a journey");
            // a text the check refuses: the name of a parameter that is the key of an item
            String refused = PAGES.replace("parameter size = 2", "parameter size = 2\n  parameter key = \"k\"");
            assertThrows(PlanException.class, () -> engineCase.probe(refused, "page"));
            Map<String, ?> none = Map.of();
            assertThrows(IllegalArgumentException.class, () -> engineCase.probe(PAGES, "page", none, Duration.ZERO));
            assertEquals(List.of(), engineCase.source().lines());
        }
    }

    static void assertRefused(EngineCase engineCase, String text, String function, Map<String, ?> arguments,
                              String says) {
        ProbeRefusedException refused = assertThrows(ProbeRefusedException.class,
                () -> engineCase.probe(text, function, arguments, WITHIN));
        assertTrue(refused.getMessage().contains(says), refused::getMessage);
    }
}
