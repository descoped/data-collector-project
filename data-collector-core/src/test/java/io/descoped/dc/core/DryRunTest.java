package io.descoped.dc.core;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.PlanException;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.DryRunRefusedException;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The dry run of one page ({@link DryRun}): a request function of a text tried against a saved response, with nothing
 * sent and nothing stored. What it gives is what a run gives for that page; what it cannot do, it refuses with a
 * message that says why, or tells as the page's failure.
 */
@ExtendWith(TestServerExtension.class)
class DryRunTest {

    static final String SECRET = "s3cr3t-api-key";
    static final String JSON = "application/json";
    static final String PAGE = "page";

    @Inject
    TestServer testServer;

    static final String PAGES = """
            specification DRY "a dry run" {
              uses api 1, jq 1
              topic "dry"
              source "https://source.test" {
                header accept = "application/json"
                header Authorization = "Bearer ${token}"
              }

              parameter token = "t0k3n-4711"
              parameter more  = "1"

              feed page "https://source.test/list?from=${from}" {
                start from = "${more}"
                items jq '.items[]' key jq '.id' {
                  var name = jq '.name'
                  store item with {
                    name = "${name}"
                  }
                  call doc(id = jq '.id', apiKey = jq '.name')
                }
                next from = jq '.next'
              }

              get doc(id, apiKey) "https://source.test/doc/${id}" {
                store document
              }
            }
            """;

    static final String LIST = """
            {"items": [{"id": "1", "name": "a"}, {"id": "2", "name": "b"}], "next": "3"}""";

    static DryRun.SavedResponse json(int status, String body) {
        return new DryRun.SavedResponse(status, Map.of("Content-Type", List.of(JSON)),
                body.getBytes(StandardCharsets.UTF_8));
    }

    static DryRun.Result dryRun(String text, String function, DryRun.SavedResponse response) {
        return DryRun.run(TextModels.read(text), function, response, Map.of(), Map.of(), Map.of());
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // the first page of a feed: its paging value is the feed's start, its items store and call, its next value is read
    // and whether the feed ends there is told; the call is told with the request it would send, and secret values are
    // masked
    @Test
    @Timeout(60)
    void thatAPageIsPrintedAsARunWouldDoIt() {
        DryRun.Result result = dryRun(PAGES, PAGE, json(200, LIST));

        String first = "{\"id\":\"1\",\"name\":\"a\"}";
        String second = "{\"id\":\"2\",\"name\":\"b\"}";
        assertEquals("""
                dry run of page
                request GET https://source.test/list?from=1
                  accept: application/json
                  Authorization: ****
                item 1
                  store item (entry) application/json, %d bytes, sha256:%s
                    state name = a
                    | %s
                  call doc(id = 1, apiKey = ****)
                    request GET https://source.test/doc/1
                      accept: application/json
                      Authorization: ****
                item 2
                  store item (entry) application/json, %d bytes, sha256:%s
                    state name = b
                    | %s
                  call doc(id = 2, apiKey = ****)
                    request GET https://source.test/doc/2
                      accept: application/json
                      Authorization: ****
                next 3
                ends false
                keep page %s
                """.formatted(first.length(), sha256(first), first, second.length(), sha256(second), second,
                        mark("1", "3")), DryRunPrinter.print(result));
    }

    // the page mark of the feed 'page' of PAGES: the feed reads no variable but its paging value, so the values are
    // the hash of nothing
    static String mark(String page, String next) {
        return "{\"feed\":\"page\",\"values\":\"e3b0c44298fc1c14\",\"page\":\"" + page + "\",\"next\":"
                + (next == null ? "null" : "\"" + next + "\"") + "}";
    }

    // a parameter the start reads, given as a task gives it, or the paging value itself, given as an argument, tries a
    // later page
    @Test
    @Timeout(60)
    void thatAParameterOrThePagingValueTriesAnotherPage() {
        Specification model = TextModels.read(PAGES);
        DryRun.Result byVariable = DryRun.run(model, PAGE, json(200, LIST), Map.of("more", "21"), Map.of(), Map.of());
        DryRun.Result byAlias = DryRun.run(model, PAGE, json(200, LIST), Map.of(), Map.of("from", "31"), Map.of());

        assertEquals("https://source.test/list?from=21", byVariable.request().url());
        assertEquals(mark("21", "3"), byVariable.keptPage());
        assertEquals("https://source.test/list?from=31", byAlias.request().url());
        assertEquals(mark("31", "3"), byAlias.keptPage());
    }

    // a paging value of a secret name is masked in the next value and in the page mark alike: the mark shows neither
    // the page's continuation token nor the next one
    @Test
    @Timeout(60)
    void thatThePagingValuesOfASecretNameAreMaskedInTheMark() {
        String text = """
                specification DRY "a secret paging value" {
                  uses api 1, jq 1
                  topic "dry"

                  feed page "https://source.test/list?token=${pageToken}" {
                    start pageToken = "first-token"
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                    next pageToken = jq '.next'
                  }
                }
                """;
        DryRun.Result result = dryRun(text, PAGE, json(200, """
                {"items": [{"id": "1"}], "next": "next-token"}"""));

        assertEquals("****", result.next());
        assertEquals("{\"feed\":\"page\",\"values\":\"e3b0c44298fc1c14\",\"page\":\"****\",\"next\":\"****\"}",
                result.keptPage());
        String printed = DryRunPrinter.print(result);
        assertFalse(printed.contains("next-token"), printed);
    }

    // the last page: no next value, so the feed ends there; a page without items ends the stream, and whether the feed
    // ends is not asked
    @Test
    @Timeout(60)
    void thatTheEndOfThePagingIsTold() {
        DryRun.Result last = dryRun(PAGES, PAGE, json(200, """
                {"items": [{"id": "9", "name": "z"}], "next": null}"""));
        DryRun.Result empty = dryRun(PAGES, PAGE, json(200, """
                {"items": [], "next": null}"""));

        assertEquals(Boolean.TRUE, last.ends());
        assertFalse(last.endOfStream());
        assertEquals(List.of("9"), last.items().stream().map(DryRun.Item::position).toList());

        assertTrue(empty.endOfStream());
        assertNull(empty.ends());
        assertNull(empty.keptPage(), "a page without items is not kept");
        assertEquals(List.of(), empty.items());
    }

    // what a dry run says the page gives is what a run publishes for it: the same positions, in the same order, and
    // the same content under each key. The source the run reads gets no request from the dry run
    @Test
    @Timeout(120)
    void thatADryRunGivesWhatARunPublishes() throws Exception {
        String text = """
                specification COMPARE "a dry run and a run" {
                  uses api 1, jq 1
                  topic "compare"

                  get list "https://source.test/list" {
                    items jq '.items[]' key jq '.id' {
                      store item with {
                        kind = "item"
                      }
                    }
                  }
                }
                """;
        String body = """
                {"items": [{"id": "b2", "v": [1, 2]}, {"id": "a1", "v": "x"}, {"id": "c3", "v": {"k": true}}]}""";
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(_ -> Answer.json(body));
            Ending ending = engineCase.run(text);
            assertEquals(Status.COMPLETED, ending.status(), () -> String.valueOf(ending.causes()));
            List<Message> messages = engineCase.messages("compare");
            int requests = engineCase.source().requests().size();

            DryRun.Result result = dryRun(text, "list", json(200, body));

            assertEquals(requests, engineCase.source().requests().size(), "the dry run sends nothing");
            assertEquals(messages.stream().map(Message::position).toList(),
                    result.items().stream().map(DryRun.Item::position).toList());
            for (int index = 0; index < messages.size(); index++) {
                Message message = messages.get(index);
                DryRun.Stored stored = result.items().get(index).stored().getFirst();
                assertEquals(message.text("item"), stored.text(), message.position());
                assertEquals(message.contents().get("item").length, stored.size(), message.position());
                assertEquals(sha256(message.text("item")), stored.sha256(), message.position());
            }
        }
    }

    // an item stream is read from the file its response goes to, as in a run
    @Test
    @Timeout(60)
    void thatAnItemStreamIsTried() {
        DryRun.Result result = dryRun("""
                specification STREAM "an item stream" {
                  uses api 1, jq 1
                  topic "stream"

                  get download "https://source.test/all" {
                    items json-items key jq '.id' {
                      store entry
                    }
                  }
                }
                """, "download", json(200, """
                [{"id": "1"}, {"id": "2"}, {"id": "3"}]"""));

        assertNull(result.failure(), result.failure());
        assertEquals(List.of("1", "2", "3"), result.items().stream().map(DryRun.Item::position).toList());
        assertEquals("entry", result.items().getFirst().stored().getFirst().key());
    }

    // an answer accept refuses fails the page at once, with the engine's message, which masks the query and gives the
    // body by its size only; the request is told all the same
    @Test
    @Timeout(60)
    void thatARefusedAnswerIsTheFailureOfThePage() {
        DryRun.Result result = dryRun(PAGES, PAGE, json(500, """
                {"error": "s3cr3t-in-the-body"}"""));

        assertNotNull(result.request());
        assertEquals(List.of(), result.items());
        assertNotNull(result.failure());
        assertTrue(result.failure().startsWith("IllegalStateException: No response received"), result.failure());
        assertTrue(result.failure().contains("HttpErrorException"), result.failure());
        assertTrue(result.failure().contains("[500]"), result.failure());
        assertFalse(result.failure().contains("s3cr3t"), "the body is given by its size only");
        assertNull(result.ends());
        assertNull(result.keptPage());
    }

    // a secret follows a value through a call: apiKey reads a setting, so the parameter code of fetch, which a call gives
    // it, is secret in fetch, and so is the parameter of a feed, and the argument of a call in the items, through a var.
    // The calls show the mask in their arguments, the URL and a header that reads it; the name code of another function,
    // whose argument reads no secret, is not secret there
    @Test
    @Timeout(60)
    void thatASecretFollowsItsValueThroughACall() {
        Specification model = TextModels.read("""
                specification SECRET "a secret argument" {
                  uses api 1, jq 1
                  topic "secret"
                  parameter apiKey = setting 'api.key'

                  get start "https://source.test/start" {
                    call fetch(code = apiKey)
                    call other(code = jq '.plain')
                    call pages(code = apiKey)
                    items jq '.items[]' key jq '.id' {
                      var held = apiKey
                      call detail(code = jq '$k' with { k = held })
                      store item
                    }
                  }

                  get detail(code) "https://source.test/detail?code=${code}" {
                  }

                  get fetch(code) "https://source.test/fetch?code=${code}" {
                    header X-Code = "c ${code}"
                  }

                  get other(code) "https://source.test/other?code=${code}" {
                  }

                  feed pages(code) "https://source.test/pages?code=${code}&page=${page}" {
                    start page = 0
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                    next page = jq '.next'
                  }
                }
                """);
        DryRun.Result result = DryRun.run(model, "start", json(200, """
                {"plain": "visible", "items": [{"id": "1"}]}"""), Map.of(), Map.of(), Map.of("spec.api.key", SECRET));

        DryRun.ReportedCall fetch = result.calls().get(0);
        assertEquals(Map.of("code", Masking.MASK), fetch.arguments());
        assertEquals("https://source.test/fetch?code=" + Masking.MASK, fetch.request().url());
        assertEquals(List.of(Masking.MASK), fetch.request().headers().get("X-Code"));
        DryRun.ReportedCall other = result.calls().get(1);
        assertEquals(Map.of("code", "visible"), other.arguments(), "code is no secret in other");
        assertEquals("https://source.test/other?code=visible", other.request().url());
        DryRun.ReportedCall pages = result.calls().get(2);
        assertEquals(Map.of("code", Masking.MASK), pages.arguments());
        assertEquals("https://source.test/pages?code=" + Masking.MASK + "&page=0", pages.request().url());
        DryRun.ReportedCall detail = result.items().getFirst().calls().getFirst();
        assertEquals(Map.of("code", Masking.MASK), detail.arguments());
        assertEquals("https://source.test/detail?code=" + Masking.MASK, detail.request().url());
        assertFalse(result.toString().contains(SECRET), result::toString);
    }

    // a parameter of the function is given as an argument of the dry run, as its call gives it: without it the dry
    // run refuses and names it; given, the page runs
    @Test
    @Timeout(60)
    void thatAParameterOfTheFunctionIsGivenAsAnArgument() {
        String text = """
                specification TOKEN "a token from a processor" {
                  uses api 1, jq 1
                  topic "token"

                  get login "https://source.test/login" {
                    process "token-reader" yields token
                    call list(token = jq '.token')
                  }

                  get list(token) "https://source.test/list?token=${token}" {
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """;
        Specification model = TextModels.read(text);
        String list = """
                {"items": [{"id": "1"}]}""";

        DryRun.SavedResponse response = json(200, list);
        DryRunRefusedException without = assertThrows(DryRunRefusedException.class,
                () -> DryRun.run(model, "list", response, Map.of(), Map.of(), Map.of()));
        DryRun.Result with = DryRun.run(model, "list", response, Map.of(), Map.of("token", "abc"), Map.of());

        assertEquals("The function 'list' takes the parameter token, and no argument gives it", without.getMessage());
        Map<String, Object> tooMany = Map.of("token", "abc", "other", "x");
        assertThrows(DryRunRefusedException.class,
                () -> DryRun.run(model, "list", response, Map.of(), tooMany, Map.of()));
        assertNull(with.failure(), with.failure());
        assertEquals("https://source.test/list?token=" + Masking.MASK, with.request().url(), "token is a secret name");
        assertEquals(List.of("1"), with.items().stream().map(DryRun.Item::position).toList());
    }

    // a call outside the items, to a feed: told with the request of the feed's first page
    @Test
    @Timeout(60)
    void thatACallOfAFeedIsToldWithItsFirstRequest() {
        DryRun.Result result = dryRun("""
                specification START "a start" {
                  uses api 1, jq 1
                  topic "start"

                  get start "https://source.test/start" {
                    call pages(from = jq '.first')
                  }

                  feed pages(from) "https://source.test/page?at=${at}" {
                    start at = "${from}"
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                    next at = jq '.next'
                  }
                }
                """, "start", json(200, """
                {"first": "7"}"""));

        assertEquals(List.of(), result.items());
        assertEquals(1, result.calls().size());
        DryRun.ReportedCall call = result.calls().getFirst();
        assertEquals("pages", call.function());
        assertEquals(Map.of("from", "7"), call.arguments());
        assertEquals("https://source.test/page?at=7", call.request().url());
        assertNull(result.ends(), "start is no feed");
    }

    // a retry while whose status the saved response does not have: the response is checked as in a run
    @Test
    @Timeout(60)
    void thatARetryWhileOfAnotherStatusRuns() {
        DryRun.Result result = dryRun(retryWhile(), "list", json(200, """
                {"items": [{"id": "1"}]}"""));

        assertNull(result.failure(), result.failure());
        assertEquals(List.of("1"), result.items().stream().map(DryRun.Item::position).toList());
    }

    static String retryWhile() {
        return """
                specification RETRY "retry while" {
                  uses api 1, jq 1
                  topic "retry"

                  get list "https://source.test/list" {
                    retry while 404 every 15s
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """;
    }

    // what a dry run cannot do is refused before anything runs, with a message that says why
    @Test
    void thatWhatADryRunCannotDoIsRefused() {
        DryRun.SavedResponse ok = json(200, "{}");
        Map<String, String> messages = new LinkedHashMap<>();
        messages.put("no function", refusal(PAGES, "missing", ok));
        messages.put("a feed whose start is a request", refusal(PAGES.replace("start from = \"${more}\"",
                "start from = get \"https://source.test/first\" jq '.first'"), PAGE, ok));
        messages.put("the saved status the retry while sends again", refusal(retryWhile(), "list", json(404, "{}")));
        messages.put("a process step", refusal("""
                specification PROCESS "a processor" {
                  uses api 1, jq 1
                  topic "process"

                  get list "https://source.test/list" {
                    items jq '.items[]' key jq '.id' {
                      process "io.descoped.Reader" yields value
                      store item
                    }
                  }
                }
                """, "list", ok));
        String signing = """
                specification SIGN "a signed grant" {
                  uses api 1, jq 1
                  topic "sign"

                  identity grant jwt {
                    bundle   "certs"
                    issuer   "me"
                    audience "https://token.example/"
                    scope    "read"
                    ttl      "30"
                  }

                  post token "https://token.example/token" {
                    body form sign grant as GRANT "assertion=${GRANT}"
                    call list(accessToken = jq '.access_token')
                  }

                  get list(accessToken) "https://source.test/list" {
                    header Authorization = "Bearer ${accessToken}"
                    items jq '.items[]' key jq '.id' {
                      store item
                      call refresh()
                    }
                  }

                  post refresh "https://token.example/token" {
                    body text sign grant as GRANT "assertion=${GRANT}"
                  }
                }
                """;
        messages.put("a signed body", refusal(signing, "token", ok));
        Specification signingModel = TextModels.read(signing);
        Map<String, Object> accessToken = Map.of("accessToken", "t");
        messages.put("a call of a function that signs", assertThrows(DryRunRefusedException.class,
                () -> DryRun.run(signingModel, "list", ok, Map.of(), accessToken, Map.of())).getMessage());

        assertEquals(List.of(
                        "The specification has no function 'missing'",
                        "The start of the feed 'page' is a request, and a dry run has one answer, the page's: give the"
                                + " paging value as the argument from",
                        "The saved response has the status 404, which the retry while of the function 'list' answers by"
                                + " sending the request again after PT15S: a dry run has one answer; save the answer"
                                + " that ends the retry",
                        "The function 'list' has a process step ('io.descoped.Reader'): a dry run runs no processor,"
                                + " which is code dc does not see into and could send or store; try a function it"
                                + " calls, with what the processor yields given as its arguments",
                        "The function 'token' signs its body with the grant of identity 'grant': a dry run loads no"
                                + " certificate bundle and signs nothing",
                        "The function 'list' calls 'refresh', whose request 'refresh' signs its body with the grant of"
                                + " identity 'grant': a dry run tells the request a call would send, and cannot make it"
                                + " without signing, which needs a certificate bundle it does not load"),
                new ArrayList<>(messages.values()), messages.keySet().toString());
    }

    static String refusal(String text, String function, DryRun.SavedResponse response) {
        return assertThrows(DryRunRefusedException.class, () -> dryRun(text, function, response)).getMessage();
    }

    // a model the check finds an error in does not run: its diagnostics are those a worker gives
    @Test
    void thatAModelWithAnErrorIsNotTried() {
        DryRun.SavedResponse response = json(200, "{}");
        PlanException refused = assertThrows(PlanException.class, () -> dryRun("""
                specification WRONG "a wrong call" {
                  uses api 1, sign 1
                  topic "wrong"

                  get list "https://source.test/list?from=${sign.hmac()}" {
                  }
                }
                """, "list", response));

        assertEquals("spec.unknown-feature", refused.diagnostics().getFirst().code());
    }
}
