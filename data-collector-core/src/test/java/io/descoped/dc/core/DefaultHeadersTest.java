package io.descoped.dc.core;

import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.OAuthProvider;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The headers dc sends by default: the User-Agent, which names the operator's contact when one is configured, the
 * Accept, which is what reads the answer, and the Accept-Language of the configuration; neither Cache-Control nor
 * Pragma. A header line of the source, of a login or of a request takes a default's place; every hop of a redirect
 * and every request of an oauth login sends them; a dry run tells what a run would add. A contact or a list of
 * languages that is not one fails the run before it sends anything, naming the key and never the value.
 */
@ExtendWith(TestServerExtension.class)
class DefaultHeadersTest {

    static final String JSON = "application/json";
    static final String XML = "application/xml, text/xml;q=0.9";
    static final String HTML = "text/html, application/xhtml+xml;q=0.9";
    static final String ANY = "*/*";
    static final String OTHER = "https://other.test";
    static final String CONTACT = "data.collector.http.contact";
    static final String LANGUAGE = "data.collector.http.accept-language";
    static final String JSON_BODY = "{\"id\": \"1\", \"next\": null, \"items\": [{\"id\": \"1\"}], "
            + "\"data\": [{\"id\": \"1\"}]}";
    static final String XML_BODY = "<r><item><id>1</id></item></r>";
    static final String HTML_BODY = "<!DOCTYPE html><html><body><h2>1</h2><ul><li data-id=\"1\">one</li></ul>"
            + "</body></html>";

    @Inject
    TestServer testServer;

    @TempDir
    Path directory;

    static String version() {
        return "data-collector/" + DefaultHeadersTest.class.getModule().getDescriptor().rawVersion().orElseThrow();
    }

    // every value of a header, whatever the case of its name, joined
    static String values(Map<String, List<String>> headers, String name) {
        List<String> values = headers.entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase(name))
                .flatMap(header -> header.getValue().stream()).toList();
        return values.isEmpty() ? null : String.join(" | ", values);
    }

    static String values(Received request, String name) {
        return values(request.headers(), name);
    }

    // the Accept of each request, by its path: one request to a path
    static Map<String, String> accepts(EngineCase engineCase) {
        return engineCase.source().requests().stream().collect(Collectors.toMap(Received::path,
                request -> values(request, "Accept"), (first, second) -> first.equals(second) ? first
                        : first + " and " + second, LinkedHashMap::new));
    }

    // a source that answers each path as its last part says: JSON, XML or HTML
    static Answer byPath(Received request) {
        String path = request.path();
        if (path.endsWith(".xml")) {
            return Answer.xml(XML_BODY);
        }
        if (path.endsWith(".html")) {
            return new Answer(200, "text/html", HTML_BODY.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }
        return Answer.json(JSON_BODY);
    }

    // the split of the items of a response decides what the request accepts; an item stream reads a file, and takes
    // anything
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "items jq '.items[]' key jq '.id' | /list.json | application/json",
            "items json-items key jq '.id' | /list.json | */*",
            "items xpath '/r/item' key xpath '/item/id' | /list.xml | application/xml, text/xml;q=0.9",
            "items xml-items key xpath '/item/id' | /list.xml | */*",
            "items css 'li' key css 'li::attr(data-id)' | /list.html | text/html, application/xhtml+xml;q=0.9"})
    @Timeout(60)
    void thatTheAcceptIsTheKindThatSplitsTheAnswer(String items, String path, String accept) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            // the item stream of json-items reads the array the document is
            engineCase.source().script(request -> items.contains("json-items") ? Answer.json("[{\"id\": \"1\"}]")
                    : byPath(request));

            Ending ending = engineCase.run("""
                    specification HEADERS "headers" {
                      uses api 1, jq 1, xpath 1, css 1
                      topic "headers"
                      source "https://source.test"

                      get list "%s" {
                        %s {
                          store item
                        }
                      }
                    }
                    """.formatted(path, items));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(Map.of(path, accept), accepts(engineCase));
        }
    }

    // every query that reads an answer decides: a call's arguments, the split of an each, accept ... when; an answer
    // that is only stored, read by more than one kind, as body or by a processor takes anything
    @Test
    @Timeout(60)
    void thatTheAcceptOfEachFunctionIsWhatReadsItsAnswer() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings().processor(TestProcessors.Recorder.class);
            engineCase.source().script(DefaultHeadersTest::byPath);

            Ending ending = engineCase.run("""
                    specification HEADERS "headers" {
                      uses api 1, jq 1, xpath 1, css 1, regex 1
                      topic "headers"
                      source "https://source.test"

                      get list "/list" {
                        items jq '.items[]' key jq '.id' {
                          store item
                          call jqArgument(id = jq '.id')
                          call xpathArgument(id = jq '.id')
                          call cssArgument(id = jq '.id')
                          call piped(id = jq '.id')
                          call body(id = jq '.id')
                          call mixed(id = jq '.id')
                          call each(id = jq '.id')
                          call when(id = jq '.id')
                          call processed(id = jq '.id')
                          call stored(id = jq '.id')
                        }
                      }

                      get jqArgument(id) "/jq" {
                        call leaf(id = jq '.id')
                      }

                      get xpathArgument(id) "/xpath.xml" {
                        call leaf(id = xpath '/r/item/id')
                      }

                      get cssArgument(id) "/css.html" {
                        call leaf(id = css 'h2')
                      }

                      get piped(id) "/piped" {
                        call leaf(id = jq '.id' | regex '[0-9]+')
                      }

                      get body(id) "/body" {
                        call leaf(id = body)
                      }

                      get mixed(id) "/mixed" {
                        call leaf(id = jq '.id')
                        call leaf(id = body | regex '[0-9]+')
                      }

                      get each(id) "/each" {
                        each jq '.data[]' {
                          call leaf(id = jq '.id')
                        }
                      }

                      get when(id) "/when" {
                        accept 200
                        accept 404 when xpath '/r/id' is "gone"
                      }

                      get processed(id) "/processed" {
                        process "io.descoped.dc.core.TestProcessors$Recorder" yields fromProcessor
                        call leaf(id = jq '.id')
                      }

                      get stored(id) "/stored" {
                        store document
                      }

                      get leaf(id) "/leaf" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Map<String, String> expected = new LinkedHashMap<>();
            expected.put("/list", JSON);
            expected.put("/jq", JSON);
            expected.put("/xpath.xml", XML);
            expected.put("/css.html", HTML);
            expected.put("/piped", JSON);
            expected.put("/body", ANY);
            expected.put("/mixed", ANY);
            expected.put("/each", JSON);
            expected.put("/when", XML);
            expected.put("/processed", ANY);
            expected.put("/stored", ANY);
            expected.put("/leaf", ANY);
            assertEquals(expected, accepts(engineCase));
        }
    }

    // the request that finds a feed's start accepts what its query reads; a page what its steps, next and stop read
    @Test
    @Timeout(60)
    void thatTheStartAndThePagesOfAFeedEachAcceptWhatTheyRead() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(DefaultHeadersTest::byPath);

            Ending ending = engineCase.run("""
                    specification HEADERS "headers" {
                      uses api 1, jq 1, xpath 1
                      topic "headers"
                      source "https://source.test"

                      feed pages "/page?p=${p}" {
                        start p = get "/start.xml" xpath '/r/item/id'
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next p = jq '.next'
                        stop when jq '.items | length' = 0
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(Map.of("/start.xml", XML, "/page", JSON), accepts(engineCase));
        }
    }

    // the User-Agent names dc and its version; no Accept-Language, Cache-Control or Pragma is sent
    @Test
    @Timeout(60)
    void thatByDefaultDcNamesItselfAndAsksForNoLanguage() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(DefaultHeadersTest::byPath);

            Ending ending = engineCase.run(SIMPLE.formatted("", ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received request = engineCase.source().requests().getFirst();
            assertEquals(version(), values(request, "User-Agent"));
            assertEquals(JSON, values(request, "Accept"));
            assertNull(values(request, "Accept-Language"));
            assertNull(values(request, "Cache-Control"));
            assertNull(values(request, "Pragma"));
        }
    }

    // a request whose items are stored; the blanks are the source's lines and the request's
    static final String SIMPLE = """
            specification HEADERS "headers" {
              uses api 1, jq 1
              topic "headers"
              source "https://source.test" {
                %s
              }

              get list "/list" {
                %s
                items jq '.items[]' key jq '.id' {
                  store item
                }
              }
            }
            """;

    @ParameterizedTest
    @ValueSource(strings = {"https://example.org/bot", "http://example.org", "mailto:ops@example.org"})
    @Timeout(60)
    void thatTheUserAgentNamesTheContactAndTheLanguagesAreSent(String contact) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(CONTACT, contact).configure(LANGUAGE, "nb-NO, nb;q=0.9, en;q=0.8, *;q=0.1");
            engineCase.source().script(DefaultHeadersTest::byPath);

            Ending ending = engineCase.run(SIMPLE.formatted("", ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received request = engineCase.source().requests().getFirst();
            assertEquals(version() + " (+" + contact + ")", values(request, "User-Agent"));
            assertEquals("nb-NO, nb;q=0.9, en;q=0.8, *;q=0.1", values(request, "Accept-Language"));
        }
    }

    // data.collector.http.user-agent is the whole value, the contact too
    @Test
    @Timeout(60)
    void thatTheConfiguredUserAgentReplacesTheWholeValue() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(CONTACT, "https://example.org/bot")
                    .configure("data.collector.http.user-agent", "a-crawler/1");
            engineCase.source().script(DefaultHeadersTest::byPath);

            Ending ending = engineCase.run(SIMPLE.formatted("", ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals("a-crawler/1", values(engineCase.source().requests().getFirst(), "User-Agent"));
        }
    }

    // a line of the source, or of the request, takes a default's place, in any case of its name
    @ParameterizedTest
    @CsvSource({"true", "false"})
    @Timeout(60)
    void thatALineOfTheSourceOrTheRequestTakesADefaultsPlace(boolean ofTheSource) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(LANGUAGE, "nb").configure(CONTACT, "mailto:ops@example.org");
            engineCase.source().script(DefaultHeadersTest::byPath);
            String lines = """
                    header user-agent = "mine/2"
                    header ACCEPT = "application/vnd.mine+json"
                    header accept-language = "se"
                    """;

            Ending ending = engineCase.run(SIMPLE.formatted(ofTheSource ? lines : "", ofTheSource ? "" : lines));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received request = engineCase.source().requests().getFirst();
            assertEquals("mine/2", values(request, "User-Agent"));
            assertEquals("application/vnd.mine+json", values(request, "Accept"));
            assertEquals("se", values(request, "Accept-Language"));
        }
    }

    // a login's header lines take the defaults' place in the requests that use it; its own requests send the defaults,
    // with an Accept from what its next reads, or anything when nothing reads their answer, unless a line sets one
    @Test
    @Timeout(60)
    void thatALoginSendsTheDefaultsAndItsHeadersTakeTheirPlace() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(LANGUAGE, "nb");
            engineCase.source().script(DefaultHeadersTest::byPath);

            Ending ending = engineCase.run("""
                    specification HEADERS "headers" {
                      uses api 1, auth 1, jq 1
                      topic "headers"
                      source "https://source.test"

                      auth api {
                        post "/token" {
                          next token = jq '.id'
                        }
                        get "/check" {
                        }
                        get "/own" {
                          header Accept = "text/own"
                          header User-Agent = "login/1"
                        }
                        header User-Agent = "session/1"
                        header Accept = "application/vnd.session+json"
                        header Accept-Language = "se"
                      }

                      get list "/list" {
                        auth api
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Map<String, String> sent = engineCase.source().requests().stream().collect(Collectors.toMap(
                    Received::path, request -> values(request, "User-Agent") + ", " + values(request, "Accept") + ", "
                            + values(request, "Accept-Language")));
            assertEquals(Map.of(
                    "/token", version() + ", application/json, nb",
                    "/check", version() + ", */*, nb",
                    "/own", "login/1, text/own, nb",
                    "/list", "session/1, application/vnd.session+json, se"), sent);
        }
    }

    // each hop of a redirect sends the defaults; a hop to another origin leaves out the source's headers, and gets
    // dc's in their place
    @Test
    @Timeout(60)
    void thatEveryHopOfARedirectSendsTheDefaults() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(LANGUAGE, "nb");
            engineCase.settings().mapping(OTHER + "=" + Simulator.baseURL(testServer, ScriptedSource.NAME) + "/other");
            engineCase.source().script(request -> "/list".equals(request.path())
                    || "/moved".equals(request.path()) ? Answer.text(302, "") : byPath(request));
            engineCase.source().answerHeaders(request -> switch (request.path()) {
                case "/list" -> Map.of("Location", "/moved");
                case "/moved" -> Map.of("Location", OTHER + "/landing");
                default -> Map.of();
            });

            Ending ending = engineCase.run(SIMPLE.formatted("header Accept = \"application/vnd.source+json\"", ""));

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("application/vnd.source+json", "application/vnd.source+json", JSON),
                    engineCase.source().requests().stream().map(request -> values(request, "Accept")).toList());
            for (Received request : engineCase.source().requests()) {
                assertEquals(version(), values(request, "User-Agent"), request::line);
                assertEquals("nb", values(request, "Accept-Language"), request::line);
            }
        }
    }

    // the requests dc makes for an oauth login ask for JSON and name dc
    @Test
    @Timeout(120)
    void thatTheRequestsOfAnOauthLoginAskForJson() throws Exception {
        Simulator.oauth().reset();
        Simulator.oauth().client(OAuthProvider.Client.withSecret("client-1", "a-client-secret"));
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(CONTACT, "https://example.org/bot").configure(LANGUAGE, "nb");
            engineCase.settings().oauth(testServer).bind("client-pw", OAuthProvider.ISSUER)
                    .secrets(directory, Map.of("client-pw", "a-client-secret"));
            engineCase.source().script(DefaultHeadersTest::byPath);

            Ending ending = engineCase.run("""
                    specification HEADERS "headers" {
                      uses api 1, auth 1
                      topic "headers"
                      source "https://source.test"

                      auth provider oauth {
                        issuer "https://issuer.test"
                        client id "client-1"
                        client secret "client-pw"
                        grant client credentials
                      }

                      get page "/page" {
                        auth provider
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(2, Simulator.oauth().requests().size(), "the metadata and the token");
            for (OAuthProvider.Received request : Simulator.oauth().requests()) {
                assertEquals(JSON, values(request.headers(), "Accept"), request::line);
                assertEquals(version() + " (+https://example.org/bot)", values(request.headers(), "User-Agent"),
                        request::line);
                assertEquals("nb", values(request.headers(), "Accept-Language"), request::line);
            }
        }
    }

    // dc's own Accept is no word of the text: an HTML page to a request whose answer jq reads, with no Accept written,
    // fails the run on reading it and is no block, so the next run reaches the host at once
    @Test
    @Timeout(60)
    void thatHtmlToARequestOnlyDcAsksJsonForIsNoBlock() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> request.repeat() == 0
                    ? new Answer(200, "text/html", HTML_BODY.getBytes(StandardCharsets.UTF_8), Duration.ZERO)
                    : byPath(request));

            Ending page = engineCase.run(SIMPLE.formatted("", ""));
            Ending after = engineCase.run(SIMPLE.formatted("", ""));

            assertEquals(WorkerStatus.FAILED, page.status());
            assertTrue(page.causes().stream().noneMatch(cause -> cause.startsWith("HostBlockedException")),
                    page.causes()::toString);
            assertEquals(WorkerStatus.COMPLETED, after.status(), after.causes()::toString);
            assertEquals(List.of(JSON, JSON), engineCase.source().requests().stream()
                    .map(request -> values(request, "Accept")).toList());
        }
    }

    // XPath reads XHTML: dc's own XML Accept does not make such a page a block, while the same Accept written by the
    // text does, as it says the source gives only XML
    @ParameterizedTest
    @CsvSource({"false, COMPLETED", "true, FAILED"})
    @Timeout(60)
    void thatXhtmlReadByXpathIsABlockOnlyByAWrittenAccept(boolean written, WorkerStatus status) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(_ -> new Answer(200, "application/xhtml+xml",
                    "<html><body><p><id>1</id></p></body></html>".getBytes(StandardCharsets.UTF_8), Duration.ZERO));

            Ending ending = engineCase.run("""
                    specification HEADERS "headers" {
                      uses api 1, xpath 1
                      topic "headers"
                      source "https://source.test"

                      get list "/list" {
                        %s
                        items xpath '/html/body/p' key xpath '/p/id' {
                          store item
                        }
                      }
                    }
                    """.formatted(written ? "header Accept = \"" + XML + "\"" : ""));

            assertEquals(status, ending.status(), ending.causes()::toString);
            assertEquals(XML, values(engineCase.source().requests().getFirst(), "Accept"));
        }
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "data.collector.http.contact | ftp://secret-4711.example.org/",
            "data.collector.http.contact | secret-4711@example.org",
            "data.collector.http.contact | mailto:secret-4711",
            "data.collector.http.contact | https://secret-4711:pw@example.org/",
            "data.collector.http.contact | https://example.org/secret-4711 bot",
            "data.collector.http.contact | https://example.org/(secret-4711)",
            "data.collector.http.contact | https:///secret-4711",
            "data.collector.http.accept-language | secret_4711",
            "data.collector.http.accept-language | abcdefghi4711",
            "data.collector.http.accept-language | en;q=4711",
            "data.collector.http.accept-language | en,, x4711"})
    @Timeout(60)
    void thatAWrongValueFailsTheRunWithoutShowingIt(String key, String value) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.configure(key, value);
            engineCase.source().script(DefaultHeadersTest::byPath);

            Ending ending = engineCase.run(SIMPLE.formatted("", ""));

            assertEquals(WorkerStatus.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("IllegalArgumentException: " + key
                    + " is not")), ending.causes()::toString);
            assertFalse(ending.causes().toString().contains("4711"), ending.causes()::toString);
            assertEquals(List.of(), engineCase.source().requests());
        }
    }

    // a dry run tells the headers the text gives, and beside them what a run would add, for the function's request and
    // for a call's
    @Test
    @Timeout(60)
    void thatADryRunTellsWhatARunWouldAdd() {
        DryRun.Result result = DryRun.run(TextModels.read("""
                specification HEADERS "headers" {
                  uses api 1, jq 1
                  topic "headers"
                  source "https://source.test" {
                    header X-Source = "here"
                  }

                  get list "/list" {
                    header accept-language = "se"
                    items jq '.items[]' key jq '.id' {
                      call detail(id = jq '.id')
                    }
                  }

                  get detail(id) "/detail/${id}" {
                    header User-Agent = "mine/2"
                    store document
                  }
                }
                """), "list", new DryRun.SavedResponse(200, Map.of(),
                JSON_BODY.getBytes(StandardCharsets.UTF_8)), Map.of(), Map.of(),
                Map.of(CONTACT, "mailto:ops@example.org", LANGUAGE, "nb"));

        assertNull(result.failure());
        assertEquals(Map.of("User-Agent", version() + " (+mailto:ops@example.org)", "Accept", JSON,
                "Accept-Encoding", "gzip, deflate"), result.request().defaults());
        assertEquals(Set.of("X-Source", "accept-language"), result.request().headers().keySet());
        DryRun.SentRequest called = result.items().getFirst().calls().getFirst().request();
        assertEquals(Map.of("Accept", ANY, "Accept-Encoding", "gzip, deflate", "Accept-Language", "nb"),
                called.defaults());
    }
}
