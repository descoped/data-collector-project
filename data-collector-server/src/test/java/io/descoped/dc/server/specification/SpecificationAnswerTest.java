package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.server.SpecificationTexts;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code PUT /tasks} answers a specification it refuses with 400 and its diagnostics, each with its place in the text
 * where one is known, and {@code POST /specifications/validate} gives the same diagnostics without running anything.
 */
@ExtendWith(TestServerExtension.class)
class SpecificationAnswerTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String SECRET = "s3cr3t-T0KEN-4711";
    static final String TASKS = "/tasks";
    static final String VALIDATE = "/specifications/validate";
    static final String DIAGNOSTICS = "diagnostics";
    static final String UNKNOWN_FEATURE = "spec.unknown-feature";
    static final String VARIABLE_UNSET = "variable.unset";
    static final String LINE = "line";
    static final String COLUMN = "column";
    static final String CODE = "code";
    static final String FIELD = "field";
    static final String ADDRESS = "address";
    static final String RANGE = "range";

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    final SourceHost feed = EventFeed.serve();

    @AfterEach
    void stopTheFeed() {
        feed.close();
    }

    // a specification of the id, its topic the id, with the functions; the first function is on line 4
    static String specification(String id, String functions) {
        return """
                specification %s "a specification" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "%s"

                %s}
                """.formatted(id, id, functions.indent(2));
    }

    // a call of a function provider the server does not have, which the uses line names
    static String wrongCall() {
        return specification("wrong-call", """
                get list "http://localhost/list?from=${sign.hmac()}" {
                }
                """).replace("regex 1", "regex 1, sign 1");
    }

    // a name no one sets, read in a step inside the items block of a feed that the start function calls
    static String wrongCallInANestedStep() {
        return specification("wrong-nested-call", """
                get start "http://localhost/start" {
                  call page()
                }

                feed page "http://localhost/list?from=${from}" {
                  start from = 0
                  items jq '.items[]' key jq '.id' {
                    store "${unset}"
                  }
                  next from = jq '.next'
                }
                """);
    }

    static String wrongQuery() {
        return specification("wrong-query", """
                get list "http://localhost/list" {
                  items jq '.[' key jq '.id' {
                    store entry
                  }
                }
                """);
    }

    static String callOfNothing() {
        return specification("call-of-nothing", """
                get list "http://localhost/list" {
                  call missing()
                }
                """);
    }

    // a wrong call in the URL, and one in a header, of the same step: the URL comes first
    static String twoErrors() {
        return specification("two-errors", """
                get list "http://localhost/list?from=${unset}" {
                  header Accept = "${unset}"
                }
                """);
    }

    // a function no call reaches, the checks' warning, and a wrong call, the compile's error
    static String warningAndError() {
        return specification("warning-and-error", """
                get list "http://localhost/list?from=${unset}" {
                }

                get unused "http://localhost/unused" {
                }
                """);
    }

    // the text is not finished, and a credential is in it
    static String broken() {
        return """
                specification broken "n" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "broken"
                  source "http://localhost" {
                    header Authorization = "Bearer %s"
                  }

                  get list "http://localhost/list" {
                """.formatted(SECRET);
    }

    // a line the language does not have, next to a credential
    static String notASpecification() {
        return """
                specification unknown "n" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "unknown"
                  token "%s"

                  get list "http://localhost/list" {
                  }
                }
                """.formatted(SECRET);
    }

    static JsonNode json(String body) {
        try {
            return JSON.readTree(body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static List<String> codes(JsonNode answer) {
        List<String> codes = new ArrayList<>();
        answer.get(DIAGNOSTICS).forEach(diagnostic -> codes.add(diagnostic.get(CODE).textValue()));
        return codes;
    }

    // the line and the column of a diagnostic, or null when it has no place
    static List<Integer> place(JsonNode diagnostic) {
        if (diagnostic.get(LINE).isNull()) {
            assertTrue(diagnostic.get(COLUMN).isNull(), diagnostic::toString);
            return null;
        }
        return List.of(diagnostic.get(LINE).intValue(), diagnostic.get(COLUMN).intValue());
    }

    // a refused PUT /tasks: 400, JSON, and its diagnostics
    JsonNode refused(String specification) {
        ResponseHelper<String> response = client.put(TASKS, specification).expect400BadRequest();
        assertEquals("application/json", response.response().headers().firstValue("Content-Type").orElse(null));
        JsonNode answer = json(response.body());
        assertEquals(List.of(DIAGNOSTICS), names(answer));
        return answer;
    }

    // a validation: 200, JSON, valid and the diagnostics
    JsonNode validated(String specification) {
        ResponseHelper<String> response = client.post(VALIDATE, specification).expect200Ok();
        assertEquals("application/json", response.response().headers().firstValue("Content-Type").orElse(null));
        JsonNode answer = json(response.body());
        assertEquals(List.of("valid", DIAGNOSTICS), names(answer));
        return answer;
    }

    static List<String> names(JsonNode object) {
        return object.properties().stream().map(Map.Entry::getKey).toList();
    }

    // no running task has one of the specification ids; the server is shared with other tests, which may run tasks
    void assertNoTask(String... ids) {
        String tasks = client.get(TASKS).expect200Ok().body();
        for (String id : ids) {
            assertFalse(tasks.contains("\"" + id + "\""), tasks);
        }
    }

    // a feature the server does not have is answered at the uses line that names it
    @Test
    void thatAFeatureTheServerDoesNotHaveIsAnsweredAtItsUsesLine() {
        JsonNode answer = refused(wrongCall());

        assertEquals(1, answer.get(DIAGNOSTICS).size(), answer::toString);
        JsonNode diagnostic = answer.get(DIAGNOSTICS).get(0);
        assertEquals(List.of("severity", CODE, ADDRESS, FIELD, RANGE, LINE, COLUMN, "message"), names(diagnostic),
                "every property, in order");
        assertEquals("ERROR", diagnostic.get("severity").textValue());
        assertEquals(UNKNOWN_FEATURE, diagnostic.get(CODE).textValue());
        assertTrue(diagnostic.get(ADDRESS).isNull(), diagnostic::toString);
        assertEquals("uses[sign]", diagnostic.get(FIELD).textValue());
        assertEquals(List.of(2, 39), place(diagnostic), "sign 1 on the uses line");
        assertTrue(diagnostic.get("message").textValue().startsWith("The feature sign is not a feature dc has: it has"
                + " api 1, "), diagnostic::toString);

        assertNoTask("wrong-call");
    }

    // a diagnostic of a text has the place of the text: the compile names the part of the model that holds it (B1)
    @Test
    void thatAWrongValueIsAnsweredWithItsDiagnosticAtItsText() {
        JsonNode answer = refused(twoErrors());

        JsonNode diagnostic = answer.get(DIAGNOSTICS).get(0);
        assertEquals(VARIABLE_UNSET, diagnostic.get(CODE).textValue());
        assertEquals("list", diagnostic.get(ADDRESS).textValue());
        assertEquals("url", diagnostic.get(FIELD).textValue());
        assertEquals(List.of(5, 12), place(diagnostic), "the URL");
        assertFalse(diagnostic.get("message").textValue().isBlank());

        assertNoTask("two-errors");
    }

    // a diagnostic of a nested step has the place of the text it is about, in the function it is written in
    @Test
    void thatAWrongCallInANestedStepIsAnsweredAtItsText() {
        JsonNode answer = refused(wrongCallInANestedStep());

        assertEquals(List.of(VARIABLE_UNSET), codes(answer), answer::toString);
        JsonNode diagnostic = answer.get(DIAGNOSTICS).get(0);
        assertTrue(diagnostic.get(ADDRESS).textValue().contains("page"), diagnostic::toString);
        assertEquals(List.of(12, 13), place(diagnostic), "the store's key in the feed page, not the function that"
                + " calls it");
    }

    @Test
    void thatAWrongQueryIsAnsweredWithItsDiagnostic() {
        JsonNode diagnostic = refused(wrongQuery()).get(DIAGNOSTICS).get(0);

        assertEquals("query.syntax", diagnostic.get(CODE).textValue());
        assertTrue(diagnostic.get(ADDRESS).textValue().startsWith("list#0"), diagnostic::toString);
        assertEquals("text", diagnostic.get(FIELD).textValue());
        assertEquals("list#0:split", diagnostic.get(ADDRESS).textValue());
        assertEquals(6, place(diagnostic).getFirst(), "the query's text");
    }

    // a diagnostic of the checks on the model has the place of what it is about
    @Test
    void thatACallOfAFunctionTheSpecificationDoesNotHaveIsAnsweredAtTheCall() {
        JsonNode answer = refused(callOfNothing());

        assertEquals(List.of("check.unknown-function"), codes(answer));
        JsonNode diagnostic = answer.get(DIAGNOSTICS).get(0);
        assertEquals("list#0", diagnostic.get(ADDRESS).textValue());
        assertEquals("target", diagnostic.get(FIELD).textValue());
        assertTrue(diagnostic.get(RANGE).isNull());
        assertEquals(6, place(diagnostic).getFirst(), "the line of the call");
    }

    @Test
    void thatTwoErrorsAreTwoDiagnosticsInOrder() {
        JsonNode answer = refused(twoErrors());

        assertEquals(List.of(VARIABLE_UNSET, VARIABLE_UNSET), codes(answer));
        assertEquals("url", answer.get(DIAGNOSTICS).get(0).get(FIELD).textValue());
        // the header's value has an address of its own
        assertTrue(answer.get(DIAGNOSTICS).get(1).get(FIELD).isNull());
        assertEquals("list:headers[Accept][0]", answer.get(DIAGNOSTICS).get(1).get(ADDRESS).textValue());
        assertEquals(6, place(answer.get(DIAGNOSTICS).get(1)).getFirst(), "the header's value");
    }

    // the answer to a refused text holds its warnings too, the model's first, and validate gives the same
    @Test
    void thatTheWarningsOfTheChecksComeFirstAndWithTheirPlace() {
        JsonNode answer = refused(warningAndError());

        assertEquals(List.of("check.unreachable-function", VARIABLE_UNSET), codes(answer));
        JsonNode warning = answer.get(DIAGNOSTICS).get(0);
        assertEquals("WARNING", warning.get("severity").textValue());
        assertEquals(List.of(8, 3), place(warning), "the function unused");
        assertEquals(answer.get(DIAGNOSTICS), validated(warningAndError()).get(DIAGNOSTICS));
    }

    // a warning alone does not stop a task, and validate says it is valid with its warning
    @Test
    @Timeout(60)
    void thatAWarningDoesNotStopATask() {
        String withAWarning = specification("with-a-warning", """
                get list "%s" {
                }

                get unused "http://localhost/unused" {
                }
                """.formatted(EventFeed.url(feed, "/api/events?position=1&pageSize=1")));

        JsonNode validation = validated(withAWarning);

        assertTrue(validation.get("valid").booleanValue(), validation::toString);
        assertEquals(List.of("check.unreachable-function"), codes(validation));
        client.put(TASKS, withAWarning).expect201Created();
    }

    // validate takes the values of the specification's parameters as query parameters, as PUT /tasks does: a value of
    // the parameter's type is valid, a name the specification has no parameter of is not, and neither shows the value
    @Test
    @Timeout(60)
    void thatValidateChecksTheParametersGiven() {
        String text = """
                specification parameters "parameters" {
                  uses api 1
                  topic "parameters-${event}"
                  parameter event = "utkast"
                  parameter pages = 10

                  get list "http://localhost/list?size=${pages}" {
                  }
                }
                """;

        JsonNode given = json(client.post(VALIDATE + "?event=fastsatt&pages=20", text).expect200Ok().body());
        assertTrue(given.get("valid").booleanValue(), given::toString);
        JsonNode unknown = json(client.post(VALIDATE + "?other=s3cr3t", text).expect200Ok().body());
        assertFalse(unknown.get("valid").booleanValue(), unknown::toString);
        assertEquals(List.of("variable.unknown-parameter"), codes(unknown));
        JsonNode typed = json(client.post(VALIDATE + "?pages=s3cr3t", text).expect200Ok().body());
        assertEquals(List.of("variable.parameter-type"), codes(typed));
        assertFalse(unknown.toString().contains("s3cr3t") || typed.toString().contains("s3cr3t"), typed::toString);
    }

    // the query of validate is read as PUT /tasks reads it: limit, read-ahead and debug are settings, not parameters,
    // and a name given twice, or a setting with a value it does not take, is 400 with a message
    @Test
    @Timeout(60)
    void thatValidateReadsTheQueryAsATaskDoes() {
        String text = """
                specification parameters "parameters" {
                  uses api 1
                  topic "parameters-${event}"
                  parameter event = "utkast"

                  get list "http://localhost/list" {
                  }
                }
                """;

        JsonNode settings = json(client.post(VALIDATE + "?limit=5&read-ahead=2&debug=true&event=fastsatt", text)
                .expect200Ok().body());
        assertTrue(settings.get("valid").booleanValue(), settings::toString);
        JsonNode twice = json(client.post(VALIDATE + "?event=a&event=b", text).expect400BadRequest().body());
        assertEquals("The parameter event is given more than once", twice.get("message").textValue());
        JsonNode wrong = json(client.post(VALIDATE + "?limit=0", text).expect400BadRequest().body());
        assertEquals("The setting limit takes a whole number from 1", wrong.get("message").textValue());
    }

    // the answer and the log say what kind of mistake the body has and where, never what the body holds
    @Test
    void thatAMistakeOfTheTextIsOneDiagnosticWithItsPlaceThatDoesNotShowTheBody() {
        StringBuilder log = new StringBuilder();
        JsonNode broken = capturingTheLog(log, () -> refused(broken()));
        JsonNode notASpecification = capturingTheLog(log, () -> refused(notASpecification()));

        for (JsonNode answer : List.of(broken, notASpecification)) {
            assertEquals(1, answer.get(DIAGNOSTICS).size(), answer::toString);
            JsonNode diagnostic = answer.get(DIAGNOSTICS).get(0);
            assertTrue(diagnostic.get(CODE).textValue().startsWith("syntax."), diagnostic::toString);
            assertTrue(diagnostic.get(ADDRESS).isNull(), diagnostic::toString);
            assertTrue(diagnostic.get(FIELD).isNull(), diagnostic::toString);
            assertTrue(diagnostic.get(RANGE).get("start").isInt(), diagnostic::toString);
            assertTrue(place(diagnostic).getFirst() > 1, diagnostic::toString);
            assertFalse(answer.toString().contains(SECRET), answer::toString);
        }
        assertEquals(4, place(notASpecification.get(DIAGNOSTICS).get(0)).getFirst(), "the line of token");
        assertTrue(log.toString().contains("syntax."), "the refusal is logged");
        assertFalse(log.toString().contains(SECRET), log::toString);
    }

    @Test
    void thatAnEmptyBodyIsOneDiagnosticWithoutAPlace() {
        for (String empty : List.of("", " \n\t ")) {
            JsonNode answer = refused(empty);

            assertEquals(List.of(SpecificationBody.EMPTY), codes(answer));
            JsonNode diagnostic = answer.get(DIAGNOSTICS).get(0);
            assertTrue(diagnostic.get(RANGE).isNull(), diagnostic::toString);
            assertNull(place(diagnostic));
            assertEquals("The specification is empty", diagnostic.get("message").textValue());
        }
    }

    // a block without a line it must have is a mistake of the text, at its place
    @Test
    void thatATextWithoutATopicIsAnsweredAtItsId() {
        JsonNode answer = refused("""
                specification no-topic "n" {
                  uses api 1
                  get list "http://localhost/list" {
                  }
                }
                """);

        assertEquals(List.of("syntax.missing"), codes(answer));
        assertEquals(List.of(1, 1), place(answer.get(DIAGNOSTICS).get(0)));
        assertNoTask("no-topic");
    }

    // what the specification names and the server does not have is the caller's mistake too
    @Test
    void thatAProcessorTheServerDoesNotHaveIsAnsweredWithADiagnosticOfItsOwn() {
        String unknownProcessor = specification("unknown-processor", """
                get list "http://localhost/list" {
                  process "no-such-processor"
                }
                """);

        JsonNode answer = refused(unknownProcessor);

        assertEquals(List.of("process.unknown-processor"), codes(answer));
        assertNull(place(answer.get(DIAGNOSTICS).get(0)));
        assertTrue(validated(unknownProcessor).get("valid").booleanValue(), "validate does not look at processors");
        assertNoTask("unknown-processor");
    }

    @Test
    @Timeout(60)
    void thatAValidSpecificationStillStartsATask() {
        String valid = specification("still-runs", """
                get list "%s" {
                }
                """.formatted(EventFeed.url(feed, "/api/events?position=1&pageSize=1")));

        client.put(TASKS, valid).expect201Created();
    }

    @Test
    void thatEveryExampleSpecificationIsValid() throws IOException {
        try (Stream<Path> files = Files.list(SpecificationTexts.SPECS)) {
            List<Path> examples = Stream.concat(files.filter(path -> path.toString().endsWith(".dc")),
                    Stream.of(SpecificationTexts.PAGE_TEST)).sorted().toList();
            assertEquals(5, examples.size());
            for (Path file : examples) {
                JsonNode answer = validated(Files.readString(file));
                assertEquals("{\"valid\":true,\"diagnostics\":[]}", answer.toString(), file::toString);
            }
        }
    }

    // the server has the fetcher browser the crawl of examples/compose/crawl names
    @Test
    void thatTheCrawlOfTheComposeSetupIsValid() throws IOException {
        Path crawl = SpecificationTexts.REPOSITORY.resolve("examples").resolve("compose").resolve("crawl")
                .resolve("crawl.dc");
        assertEquals("{\"valid\":true,\"diagnostics\":[]}", validated(Files.readString(crawl)).toString());
    }

    // the server has the fetcher browser, which opens the sessions the journey of examples/compose/journey runs in
    @Test
    void thatTheJourneyOfTheComposeSetupIsValid() throws IOException {
        Path journey = SpecificationTexts.REPOSITORY.resolve("examples").resolve("compose").resolve("journey")
                .resolve("journey.dc");
        assertEquals("{\"valid\":true,\"diagnostics\":[]}", validated(Files.readString(journey)).toString());
    }

    @Test
    void thatValidateGivesTheDiagnosticsPutGives() {
        for (String specification : List.of(wrongCall(), wrongQuery(), callOfNothing(), twoErrors(), broken())) {
            JsonNode validation = validated(specification);
            assertFalse(validation.get("valid").booleanValue(), validation::toString);
            assertEquals(refused(specification).get(DIAGNOSTICS), validation.get(DIAGNOSTICS));
        }
        assertNoTask("wrong-call", "wrong-query", "call-of-nothing", "two-errors", "broken");
    }

    // a variable no call path sets: validate gives its diagnostic at the text that reads it, with its line and column,
    // and PUT /tasks refuses it with the same; the message names the variable and shows no text
    @Test
    void thatAVariableNoPathSetsIsAnsweredAtTheTextThatReadsIt() {
        String specification = specification("unset-variable", """
                get list "http://localhost/list?from=%s" {
                  call item()
                }

                get item "http://localhost/item/${id}" {
                }
                """.formatted("${missing}"));
        JsonNode validation = validated(specification);

        assertFalse(validation.get("valid").booleanValue(), validation::toString);
        assertEquals(List.of("variable.unset", "variable.unset"), codes(validation), validation::toString);
        JsonNode url = validation.get(DIAGNOSTICS).get(0);
        assertEquals("list", url.get(ADDRESS).textValue());
        assertEquals("url", url.get(FIELD).textValue());
        assertEquals(List.of(5, 12), place(url), "the URL of list");
        assertTrue(url.get("message").textValue().contains("missing"), url::toString);
        assertFalse(url.get("message").textValue().contains("localhost"), url::toString);
        JsonNode item = validation.get(DIAGNOSTICS).get(1);
        assertEquals("item", item.get(ADDRESS).textValue());
        assertEquals(List.of(9, 12), place(item), "the URL of item, the function that reads id");
        assertEquals(validation.get(DIAGNOSTICS), refused(specification).get(DIAGNOSTICS));
        assertNoTask("unset-variable");
    }

    @Test
    void thatValidateIsAuthenticated() throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server.testURL(VALIDATE)))
                    .POST(HttpRequest.BodyPublishers.ofString(wrongCall()));

            HttpResponse<String> without = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> wrong = http.send(request.header("Authorization", "Bearer wrong-token").build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(401, without.statusCode());
            assertEquals("", without.body());
            assertEquals(401, wrong.statusCode());
            assertEquals("", wrong.body());
        }
    }

    @Test
    void thatValidateAnswersOnlyAPostOfItsPath() {
        client.get(VALIDATE).expect400BadRequest();
        client.post("/specifications", wrongCall()).expect400BadRequest();
    }

    // what is written to standard out and standard error while the action runs, where the test log goes, is added
    // to the log
    static <T> T capturingTheLog(StringBuilder log, Supplier<T> action) {
        PrintStream out = System.out;
        PrintStream err = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        PrintStream capturing = new PrintStream(captured, true, StandardCharsets.UTF_8);
        System.setOut(capturing);
        System.setErr(capturing);
        try {
            return action.get();
        } finally {
            System.setOut(out);
            System.setErr(err);
            log.append(captured.toString(StandardCharsets.UTF_8));
        }
    }
}
