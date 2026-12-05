package io.descoped.dc.core;

import io.descoped.dc.api.model.Specification;
import io.descoped.dc.api.plan.PlanException;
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

    static final String JSON = "application/json";
    static final String PAGE = "page";

    @Inject
    TestServer testServer;

    static final String PAGES = """
            specification DRY "a dry run" {
              topic "dry"
              header accept = "application/json"
              header Authorization = "Bearer ${token}"

              var token = "t0k3n-4711"
              var more  = "1"

              paginate pages {
                cursor from = more
                until more is null
                keep-pages
                call page()
              }

              get page "https://source.test/list?from=${from}" {
                items jq '.items[]' key jq '.id' {
                  var name = jq '.name'
                  store item with {
                    name = "${name}"
                  }
                  call doc(id = jq '.id', apiKey = jq '.name')
                }
                next more = jq '.next'
              }

              get doc "https://source.test/doc/${id}" {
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
        return DryRun.run(TextModels.read(text), function, response, Map.of(), Map.of());
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    // the specification's entry limit is not applied: a limit smaller than the page cuts nothing, and the page is kept
    @Test
    @Timeout(60)
    void thatTheEntryLimitOfTheSpecificationIsNotApplied() {
        String limited = PAGES.replace("  topic \"dry\"\n", "  topic \"dry\"\n  limit 1 entries\n");
        assertTrue(limited.contains("limit 1 entries"), limited);

        DryRun.Result result = dryRun(limited, PAGE, json(200, LIST));

        assertEquals(List.of("1", "2"), result.items().stream().map(DryRun.Item::position).toList());
        assertEquals("1", result.keptPage());
    }

    // the page of a paginate: its cursor is the paginate's first, its items store and call, its next values are read
    // and its until is evaluated; the call is told with the request it would send, and secret values are masked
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
                next more = 3
                until false
                keep page 1
                """.formatted(first.length(), sha256(first), first, second.length(), sha256(second), second),
                DryRunPrinter.print(result));
    }

    // the cursor's variable, or its alias, given as a variable tries a later page
    @Test
    @Timeout(60)
    void thatAVariableTriesAnotherPage() {
        Specification model = TextModels.read(PAGES);
        DryRun.Result byVariable = DryRun.run(model, PAGE, json(200, LIST), Map.of("more", "21"), Map.of());
        DryRun.Result byAlias = DryRun.run(model, PAGE, json(200, LIST), Map.of("from", "31"), Map.of());

        assertEquals("https://source.test/list?from=21", byVariable.request().url());
        assertEquals("21", byVariable.keptPage());
        assertEquals("https://source.test/list?from=31", byAlias.request().url());
        assertEquals("31", byAlias.keptPage());
    }

    // the last page: no next value, so the until holds; a page without items ends the stream, and its until is not
    // evaluated
    @Test
    @Timeout(60)
    void thatTheEndOfThePagingIsTold() {
        DryRun.Result last = dryRun(PAGES, PAGE, json(200, """
                {"items": [{"id": "9", "name": "z"}], "next": null}"""));
        DryRun.Result empty = dryRun(PAGES, PAGE, json(200, """
                {"items": [], "next": null}"""));

        assertEquals(Boolean.TRUE, last.until());
        assertFalse(last.endOfStream());
        assertEquals(List.of("9"), last.items().stream().map(DryRun.Item::position).toList());

        assertTrue(empty.endOfStream());
        assertNull(empty.until());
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
        assertNull(result.until());
        assertNull(result.keptPage());
    }

    // a variable that another function's process step gives is not there: the page fails and names it; given as a
    // variable, the page runs
    @Test
    @Timeout(60)
    void thatAVariableOfAProcessElsewhereIsGivenByTheCaller() {
        String text = """
                specification TOKEN "a token from a processor" {
                  topic "token"

                  get login "https://source.test/login" {
                    process "token-reader" yields token
                    call list(token = jq '.token')
                  }

                  get list "https://source.test/list?token=${token}" {
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """;
        Specification model = TextModels.read(text);
        String list = """
                {"items": [{"id": "1"}]}""";

        DryRun.Result without = DryRun.run(model, "list", json(200, list), Map.of(), Map.of());
        DryRun.Result with = DryRun.run(model, "list", json(200, list), Map.of("token", "abc"), Map.of());

        assertNull(without.request(), "the URL could not be filled");
        assertNotNull(without.failure());
        assertTrue(without.failure().contains("variable 'token' is undefined"), without.failure());
        assertNull(with.failure(), with.failure());
        assertEquals("https://source.test/list?token=abc", with.request().url());
        assertEquals(List.of("1"), with.items().stream().map(DryRun.Item::position).toList());
    }

    // a call outside the items, to a paginate: told with the request of the paginate's first page
    @Test
    @Timeout(60)
    void thatACallOfAPaginateIsToldWithItsFirstRequest() {
        DryRun.Result result = dryRun("""
                specification START "a start" {
                  topic "start"

                  get start "https://source.test/start" {
                    call pages(from = jq '.first')
                  }

                  paginate pages {
                    cursor at = from
                    until from is null
                    call page()
                  }

                  get page "https://source.test/page?at=${at}" {
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                    next from = jq '.next'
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
        assertNull(result.until(), "no paginate calls start");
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
        messages.put("a paginate", refusal(PAGES, "pages", ok));
        messages.put("the saved status the retry while sends again", refusal(retryWhile(), "list", json(404, "{}")));
        messages.put("a process step", refusal("""
                specification PROCESS "a processor" {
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

                  get list "https://source.test/list" {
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
        messages.put("a call of a function that signs", refusal(signing, "list", ok));

        assertEquals(List.of(
                        "The specification has no function 'missing'",
                        "'pages' is a paginate, and a dry run tries one page: give the id of the function it calls, 'page'",
                        "The saved response has the status 404, which the retry while of the function 'list' answers by"
                                + " sending the request again after PT15S: a dry run has one answer; save the answer"
                                + " that ends the retry",
                        "The function 'list' has a process step ('io.descoped.Reader'): a dry run runs no processor,"
                                + " which is code dc does not see into and could send or store; try a function without"
                                + " one, and give what a processor yields as variables",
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
        PlanException refused = assertThrows(PlanException.class, () -> dryRun("""
                specification WRONG "a wrong expression" {
                  topic "wrong"

                  get list "https://source.test/list?from=${}" {
                  }
                }
                """, "list", json(200, "{}")));

        assertEquals("expression.syntax", refused.diagnostics().getFirst().code());
    }
}
