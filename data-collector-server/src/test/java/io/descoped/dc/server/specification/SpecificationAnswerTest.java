package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.Specification;
import io.descoped.dc.api.node.builder.SpecificationBuilder;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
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

import static io.descoped.dc.api.Builders.context;
import static io.descoped.dc.api.Builders.execute;
import static io.descoped.dc.api.Builders.get;
import static io.descoped.dc.api.Builders.jqpath;
import static io.descoped.dc.api.Builders.process;
import static io.descoped.dc.api.Builders.sequence;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code PUT /tasks} answers a specification it refuses with 400 and its diagnostics, and
 * {@code POST /specifications/validate} gives the same diagnostics without running anything.
 */
@ExtendWith(TestServerExtension.class)
class SpecificationAnswerTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String SECRET = "s3cr3t-T0KEN-4711";
    static final String TASKS = "/tasks";
    static final String VALIDATE = "/specifications/validate";

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    static SpecificationBuilder specification(String id) {
        return Specification.start(id, "a specification", "list")
                .configure(context().topic(id));
    }

    static String wrongExpression() {
        return specification("wrong-expression")
                .function(get("list").url("http://localhost/list?from=${}"))
                .serialize();
    }

    static String wrongQuery() {
        return specification("wrong-query")
                .function(get("list").url("http://localhost/list")
                        .pipe(sequence(jqpath(".[")).expected(jqpath(".id"))))
                .serialize();
    }

    static String unknownExecute() {
        return specification("unknown-execute")
                .function(get("list").url("http://localhost/list")
                        .pipe(execute("missing")))
                .serialize();
    }

    // a wrong expression in the URL, and one that nothing closes in a header, of the same step: the URL comes first
    static String twoErrors() {
        return specification("two-errors")
                .function(get("list").url("http://localhost/list?from=${}")
                        .header("Accept", "${unclosed"))
                .serialize();
    }

    // the specification is not finished, and a credential is in it
    static String broken() {
        return "{\"type\":\"Specification\",\"id\":\"broken\",\"name\":\"n\",\"startFunctionId\":\"list\",\"functions\":"
                + "{\"list\":{\"type\":\"Get\",\"id\":\"list\",\"url\":\"http://localhost/list\",\"headers\":"
                + "{\"Authorization\":[\"Bearer " + SECRET + "\"]";
    }

    // JSON, but not a specification: a node of a type dc does not know, next to a credential
    static String notASpecification() {
        return "{\"type\":\"Specification\",\"id\":\"unknown-type\",\"name\":\"n\",\"startFunctionId\":\"list\",\"functions\":"
                + "{\"list\":{\"type\":\"Fetch\",\"id\":\"list\",\"token\":\"" + SECRET + "\"}}}";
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
        answer.get("diagnostics").forEach(diagnostic -> codes.add(diagnostic.get("code").textValue()));
        return codes;
    }

    // a refused PUT /tasks: 400, JSON, and its diagnostics
    JsonNode refused(String specification) {
        ResponseHelper<String> response = client.put(TASKS, specification).expect400BadRequest();
        assertEquals("application/json", response.response().headers().firstValue("Content-Type").orElse(null));
        JsonNode answer = json(response.body());
        assertEquals(List.of("diagnostics"), names(answer));
        return answer;
    }

    // a validation: 200, JSON, valid and the diagnostics
    JsonNode validated(String specification) {
        ResponseHelper<String> response = client.post(VALIDATE, specification).expect200Ok();
        assertEquals("application/json", response.response().headers().firstValue("Content-Type").orElse(null));
        JsonNode answer = json(response.body());
        assertEquals(List.of("valid", "diagnostics"), names(answer));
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

    @Test
    void thatAWrongExpressionIsAnsweredWithItsDiagnostic() {
        JsonNode answer = refused(wrongExpression());

        assertEquals(1, answer.get("diagnostics").size(), answer::toString);
        JsonNode diagnostic = answer.get("diagnostics").get(0);
        assertEquals(List.of("severity", "code", "address", "field", "range", "message"), names(diagnostic),
                "every property, in order, and no origin");
        assertEquals("ERROR", diagnostic.get("severity").textValue());
        assertEquals("expression.syntax", diagnostic.get("code").textValue());
        assertEquals("list", diagnostic.get("address").textValue());
        assertEquals("url", diagnostic.get("field").textValue());
        assertTrue(diagnostic.get("range").get("start").isInt() && diagnostic.get("range").get("end").isInt(), diagnostic::toString);
        assertFalse(diagnostic.get("message").textValue().isBlank());

        assertNoTask("wrong-expression");
    }

    @Test
    void thatAWrongQueryIsAnsweredWithItsDiagnostic() {
        JsonNode diagnostic = refused(wrongQuery()).get("diagnostics").get(0);

        assertEquals("query.syntax", diagnostic.get("code").textValue());
        assertEquals("expression", diagnostic.get("field").textValue());
        assertTrue(diagnostic.get("address").textValue().startsWith("list#0"), diagnostic::toString);
    }

    @Test
    void thatAnExecuteOfAnUnknownFunctionIsAnsweredWithItsDiagnostic() {
        JsonNode answer = refused(unknownExecute());

        assertEquals(List.of("execute.unknown-function"), codes(answer));
        JsonNode diagnostic = answer.get("diagnostics").get(0);
        assertEquals("list#0", diagnostic.get("address").textValue());
        assertEquals("executeId", diagnostic.get("field").textValue());
        assertTrue(diagnostic.get("range").isNull());
    }

    @Test
    void thatTwoErrorsAreTwoDiagnosticsInOrder() {
        JsonNode answer = refused(twoErrors());

        assertEquals(List.of("expression.syntax", "expression.unterminated"), codes(answer));
        assertEquals("url", answer.get("diagnostics").get(0).get("field").textValue());
        assertEquals("headers[Accept]", answer.get("diagnostics").get(1).get("field").textValue());
    }

    // the answer and the log say what kind of problem the body has and where, never what the body holds
    @Test
    void thatAnUnreadableBodyIsOneDiagnosticThatDoesNotShowTheBody() {
        StringBuilder log = new StringBuilder();
        JsonNode broken = capturingTheLog(log, () -> refused(broken()));
        JsonNode notASpecification = capturingTheLog(log, () -> refused(notASpecification()));
        JsonNode empty = refused("");

        for (JsonNode answer : List.of(broken, notASpecification, empty)) {
            assertEquals(List.of("specification.unreadable"), codes(answer));
            JsonNode diagnostic = answer.get("diagnostics").get(0);
            assertTrue(diagnostic.get("address").isNull(), diagnostic::toString);
            assertTrue(diagnostic.get("field").isNull(), diagnostic::toString);
            assertTrue(diagnostic.get("range").isNull(), diagnostic::toString);
            assertFalse(answer.toString().contains(SECRET), answer::toString);
        }
        assertTrue(broken.get("diagnostics").get(0).get("message").textValue()
                .matches("The body does not parse as JSON or YAML, at line 1, column \\d+"), broken::toString);
        assertEquals("The body is empty", empty.get("diagnostics").get(0).get("message").textValue());
        assertTrue(log.toString().contains("specification.unreadable"), "the refusal is logged");
        assertFalse(log.toString().contains(SECRET), log::toString);
    }

    // what the specification names and the server does not have, or leaves out, is the caller's mistake too
    @Test
    void thatWhatTheServerCannotRunIsAnsweredWithADiagnosticOfItsOwn() {
        String unknownProcessor = specification("unknown-processor")
                .function(get("list").url("http://localhost/list").pipe(process("no-such-processor")))
                .serialize();
        String withoutTopic = "{\"type\":\"Specification\",\"id\":\"no-topic\",\"name\":\"n\",\"startFunctionId\":\"list\","
                + "\"configure\":[{\"type\":\"SpecificationContext\"}],"
                + "\"functions\":{\"list\":{\"type\":\"Get\",\"id\":\"list\",\"url\":\"http://localhost/list\"}}}";
        String withoutId = "{\"type\":\"Specification\",\"id\":null,\"name\":\"n\",\"startFunctionId\":\"list\","
                + "\"functions\":{\"list\":{\"type\":\"Get\",\"id\":\"list\",\"url\":\"http://localhost/list\"}}}";

        assertEquals(List.of("process.unknown-processor"), codes(refused(unknownProcessor)));
        assertEquals(List.of("specification.no-topic"), codes(refused(withoutTopic)));
        assertEquals(List.of("specification.no-id"), codes(refused(withoutId)));
        assertEquals(List.of("specification.no-id"), codes(refused(withoutId.replace("\"id\":null", "\"id\":\"\""))));
        assertNoTask("unknown-processor", "no-topic");
    }

    // a missing id and a missing topic are the specification's own, so the check reports them too, before what the
    // compile finds; a processor is the server's and is not looked at
    @Test
    void thatTheCheckReportsAMissingIdAndTopicFirst() {
        String withoutIdAndTopic = "{\"type\":\"Specification\",\"id\":\"\",\"name\":\"n\",\"startFunctionId\":\"list\","
                + "\"configure\":[{\"type\":\"SpecificationContext\"}],"
                + "\"functions\":{\"list\":{\"type\":\"Get\",\"id\":\"list\",\"url\":\"http://localhost/${\"}}}";

        JsonNode answer = validated(withoutIdAndTopic);

        assertFalse(answer.get("valid").asBoolean());
        assertEquals(List.of("specification.no-id", "specification.no-topic", "expression.unterminated"), codes(answer));
        assertEquals(codes(answer), codes(refused(withoutIdAndTopic)), "PUT /tasks answers the same list");
    }

    @Test
    @Timeout(60)
    void thatAValidSpecificationStillStartsATask() {
        String valid = Specification.start("still-runs", "a valid specification", "list")
                .configure(context().topic("still-runs"))
                .function(get("list").url(server.testURL("/api/events?position=1&pageSize=1")))
                .serialize();

        client.put(TASKS, valid).expect201Created();
    }

    @Test
    void thatEveryExampleSpecificationIsValid() throws IOException {
        try (Stream<Path> files = Files.list(examples())) {
            for (Path file : files.filter(path -> path.toString().endsWith(".json")).sorted().toList()) {
                JsonNode answer = validated(Files.readString(file));
                assertEquals("{\"valid\":true,\"diagnostics\":[]}", answer.toString(), file::toString);
            }
        }
    }

    @Test
    void thatValidateGivesTheDiagnosticsPutGives() {
        for (String specification : List.of(wrongExpression(), wrongQuery(), unknownExecute(), twoErrors(), broken())) {
            JsonNode validation = validated(specification);
            assertFalse(validation.get("valid").booleanValue(), validation::toString);
            assertEquals(refused(specification).get("diagnostics"), validation.get("diagnostics"));
        }
        assertNoTask("wrong-expression", "wrong-query", "unknown-execute", "two-errors", "broken");
    }

    @Test
    void thatValidateIsAuthenticated() throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server.testURL(VALIDATE)))
                    .POST(HttpRequest.BodyPublishers.ofString(wrongExpression()));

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
        client.post("/specifications", wrongExpression()).expect400BadRequest();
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

    // the examples of the repository: the nearest directory above the working directory that has examples/specs
    static Path examples() {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            if (Files.isDirectory(dir.resolve("examples").resolve("specs"))) {
                return dir.resolve("examples").resolve("specs");
            }
        }
        throw new IllegalStateException("examples/specs not found");
    }
}
