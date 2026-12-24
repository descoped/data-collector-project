package io.descoped.dc.server.limits;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code /admissions}: a client outside dc waits for a permit of a host the operator declared, sends its request, and
 * tells the answer; {@code GET /limits/<host>} shows it as it shows a task's requests. Each test has a host of its own,
 * since the limiter is the server's.
 */
@Timeout(60)
class AdmissionEndpointTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String NONE = UUID.randomUUID().toString();

    private static TestServer server;
    private static TestClient client;

    private static DynamicConfiguration declaring(String... values) {
        DynamicConfiguration.Builder builder = DynamicConfiguration.builder()
                .value("data.collector.content.store", "rawdata")
                .value("rawdata.client.provider", "discard")
                // where the first test server of a JVM removes the host state of the last build
                .value("data.collector.lmdb.directory", "./target/test-server");
        for (int i = 0; i < values.length; i += 2) {
            builder.value(DeclaredHosts.PREFIX + values[i], values[i + 1]);
        }
        return builder.build();
    }

    @BeforeAll
    static void start() {
        server = TestServer.create(declaring(
                "one.origin", "https://one.vendor.example", "one.limits", "at most 1 at once",
                "gone.origin", "https://gone.vendor.example", "gone.limits", "at most 1 at once",
                "tokens.origin", "https://tokens.vendor.example",
                "tokens.limits", "budget 6000 per 1m\ncost 10 or jq '.usage.total'",
                "wall.origin", "https://wall.vendor.example", "wall.limits", "blocked when status 451",
                "plain.origin", "https://plain.vendor.example"));
        server.start();
        client = TestClient.create(server);
    }

    @AfterAll
    static void stop() {
        server.stop();
    }

    private static JsonNode json(ResponseHelper<String> response) throws IOException {
        return JSON.readTree(response.body());
    }

    private static ResponseHelper<String> ask(String host, String within) {
        return client.post("/admissions", """
                {"url": "https://%s/v1/messages?key=s3cret", "method": "POST", "within": "%s"}""".formatted(host,
                within));
    }

    private static String admitted(String host) throws IOException {
        ResponseHelper<String> response = ask(host, "PT10S").expect201Created();
        String id = json(response).get("id").textValue();
        assertEquals("/admissions/" + id, response.response().headers().firstValue("Location").orElseThrow());
        return id;
    }

    private static JsonNode limits(String host) throws IOException {
        return json(client.get("/limits/" + host).expect200Ok());
    }

    @Test
    void thatAPermitIsHeldUntilItIsAnsweredOrGivenUp() throws IOException {
        String host = "one.vendor.example";
        String first = admitted(host);
        assertEquals(1, limits(host).get("inFlight").intValue());

        ResponseHelper<String> late = ask(host, "PT0.05S").expectAnyOf(409);
        assertEquals("late", json(late).get("reason").textValue());
        assertFalse(late.body().contains("s3cret"), late::body);

        ResponseHelper<String> answer = client.post("/admissions/" + first + "/answer", """
                {"status": 200, "headers": {"x-any": "1"}}""").expect200Ok();
        assertFalse(json(answer).get("blocked").booleanValue());
        assertEquals(0, limits(host).get("inFlight").intValue());
        client.post("/admissions/" + first + "/answer", "{\"status\": 200}").expect404NotFound();

        String second = admitted(host);
        client.delete("/admissions/" + second).expect200Ok();
        client.delete("/admissions/" + second).expect404NotFound();

        String third = admitted(host);
        client.post("/admissions/" + third + "/answer", "{}").expect200Ok();
        assertEquals(0, limits(host).get("inFlight").intValue());
    }

    private static void awaitWaiting(String host) throws IOException {
        while (limits(host).get("waiting").intValue() == 0) {
            Thread.onSpinWait();
        }
    }

    // a client that went away while it waited never learns the id of its admission: the place goes to the next
    @Test
    void thatAClientThatIsGoneWhenItIsAdmittedHoldsNoPlace() throws Exception {
        String host = "gone.vendor.example";
        String first = admitted(host);
        URI uri = URI.create(client.getTestUriResolver().testURL("/admissions"));
        byte[] body = "{\"url\": \"https://%s/\", \"method\": \"POST\", \"within\": \"PT30S\"}".formatted(host)
                .getBytes(StandardCharsets.UTF_8);
        try (Socket socket = new Socket(uri.getHost(), uri.getPort())) {
            socket.getOutputStream().write(("POST /admissions HTTP/1.1\r\nHost: " + uri.getAuthority()
                    + "\r\nAuthorization: " + client.getTestUriResolver().authorization().orElseThrow() + "\r\nContent-Length: " + body.length + "\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().write(body);
            socket.getOutputStream().flush();
            awaitWaiting(host);
        }
        client.delete("/admissions/" + first).expect200Ok();
        client.delete("/admissions/" + admitted(host)).expect200Ok();
    }

    // the look at the connection before the answer takes no byte of a request that follows on it
    @Test
    void thatARequestSentBehindAWaitingOneIsAnsweredToo() throws Exception {
        String host = "gone.vendor.example";
        String first = admitted(host);
        URI uri = URI.create(client.getTestUriResolver().testURL("/admissions"));
        String headers = " HTTP/1.1\r\nHost: " + uri.getAuthority() + "\r\nAuthorization: "
                + client.getTestUriResolver().authorization().orElseThrow() + "\r\n";
        String body = "{\"url\": \"https://%s/\", \"method\": \"POST\", \"within\": \"PT30S\"}".formatted(host);
        try (Socket socket = new Socket(uri.getHost(), uri.getPort())) {
            socket.getOutputStream().write(("POST /admissions" + headers + "Content-Length: " + body.length()
                    + "\r\n\r\n" + body).getBytes(StandardCharsets.US_ASCII));
            awaitWaiting(host);
            socket.getOutputStream().write(("GET /limits/" + host + headers + "Connection: close\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            client.delete("/admissions/" + first).expect200Ok();
            String answers = new String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(answers.startsWith("HTTP/1.1 201 "), answers);
            assertTrue(answers.contains("HTTP/1.1 200 "), answers);
            String id = answers.substring(answers.indexOf("Location: /admissions/") + 22).substring(0, 36);
            client.delete("/admissions/" + id).expect200Ok();
        }
    }

    @Test
    void thatTheTokensOfAnAnswerAreSpentOfTheBudget() throws IOException {
        String host = "tokens.vendor.example";
        ResponseHelper<String> asked = ask(host, "PT10S").expect201Created();
        assertTrue(json(asked).get("readsBody").booleanValue());
        assertEquals(900_000, json(asked).get("expiresInMillis").intValue());
        client.post("/admissions/" + json(asked).get("id").textValue() + "/answer", """
                {"status": 200, "body": {"usage": {"total": 900}}}""").expect200Ok();
        assertEquals(900, limits(host).get("budgets").get(0).get("spent").intValue());
        assertEquals("late", json(ask(host, "PT0.05S").expectAnyOf(409)).get("reason").textValue());
    }

    @Test
    void thatABlockIsToldAndRefusesTheNextUntilItIsCleared() throws IOException {
        String host = "wall.vendor.example";
        ResponseHelper<String> answer = client.post("/admissions/" + admitted(host) + "/answer",
                "{\"status\": 451}").expect200Ok();
        assertTrue(json(answer).get("blocked").booleanValue());
        assertEquals("blocked", json(ask(host, "PT0.05S").expectAnyOf(409)).get("reason").textValue());
        client.delete("/limits/" + host).expect200Ok();
        client.delete("/admissions/" + admitted(host)).expect200Ok();
    }

    @Test
    void thatAHostWithNoLimitsOfItsOwnIsAdmittedAndAnUndeclaredOneIsNot() throws IOException {
        assertFalse(json(ask("plain.vendor.example", "PT10S").expect201Created()).get("readsBody").booleanValue());
        ResponseHelper<String> other = ask("other.vendor.example", "PT0.05S").expect404NotFound();
        assertEquals("undeclared", json(other).get("reason").textValue());
        assertFalse(other.body().contains("other.vendor.example"), other::body);
    }

    @Test
    void thatABodyOrAPathNotOfItsFormIsRefused() throws IOException {
        for (String body : new String[]{"", "[]", "{", "{}", "{\"url\": \"ftp://one.vendor.example\"}",
                "{\"url\": \"not a url s3cret\"}", "{\"url\": \"https://one.vendor.example\", \"within\": \"PT61S\"}",
                "{\"url\": \"https://one.vendor.example\", \"within\": \"PT0S\"}",
                "{\"url\": \"https://one.vendor.example\", \"within\": \"soon\"}",
                "{\"url\": \"https://one.vendor.example\", \"s3cret\": 1}"}) {
            ResponseHelper<String> refused = client.post("/admissions", body).expect400BadRequest();
            assertFalse(refused.body().contains("s3cret"), refused::body);
        }
        String id = admitted("plain.vendor.example");
        for (String body : new String[]{"{\"status\": 99}", "{\"status\": \"200\"}", "{\"headers\": {}}",
                "{\"status\": 200, \"headers\": {\"a\": 1}}", "{\"status\": 200, \"headers\": []}"}) {
            client.post("/admissions/" + id + "/answer", body).expect400BadRequest();
        }
        client.delete("/admissions/" + id).expect200Ok();

        client.delete("/admissions").expect400BadRequest();
        client.post("/admissions/" + NONE, "{}").expect400BadRequest();
        client.post("/admissions/" + NONE + "/answer", "{}").expect404NotFound();
        client.delete("/admissions/not-an-id").expect404NotFound();
    }

    @Test
    void thatItRequiresTheToken() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            URI uri = URI.create(client.getTestUriResolver().testURL("/admissions"));
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(uri)
                    .POST(HttpRequest.BodyPublishers.ofString("{}")).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(401, response.statusCode());
        }
    }

    @Test
    void thatADeclarationWithAMistakeStopsTheStart() {
        DynamicConfiguration wrong = declaring("vendor.origin", "https://api.vendor.example", "vendor.limits",
                "busy when status 404");
        Throwable cause = assertThrows(RuntimeException.class, () -> TestServer.create(wrong));
        StringBuilder messages = new StringBuilder();
        for (; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        assertTrue(messages.toString().contains(DeclaredHosts.PREFIX + "vendor.limits is not the lines of a limits"
                + " block: limits.reserved-status in line 1"), messages::toString);
    }
}
