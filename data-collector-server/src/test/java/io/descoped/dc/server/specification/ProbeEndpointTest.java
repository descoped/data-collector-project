package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code POST /specifications/probe}: the one request of a function sent to its source, as a task of the server sends
 * it, and its answer given as JSON, with no step run, no task made and nothing stored; a text the check refuses is
 * answered with its diagnostics, and what a probe cannot do with a message.
 */
@ExtendWith(TestServerExtension.class)
class ProbeEndpointTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String PROBE = "/specifications/probe";
    static final String TOKEN = "t0k3n-of-the-source-4711";
    static final String LIST = """
            {"items": [{"id": "1"}, {"id": "2"}], "next": "3"}""";

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    SourceHost host;
    ScriptedSource source;

    @BeforeEach
    void serve() {
        host = SourceHost.start();
        source = new ScriptedSource();
        host.serve(ScriptedSource.NAME, source);
    }

    @AfterEach
    void close() {
        host.close();
    }

    // a feed and the document of each entry, at the scripted source; the token is a parameter, as a task gives one
    String text() {
        return """
                specification PROBED "a probed source" {
                  uses api 1, jq 1
                  topic "probe-endpoint"
                  source "%s" {
                    header accept = "application/json"
                    header Authorization = "Bearer ${token}"
                  }
                  parameter token = "none"

                  feed page "/list?from=${from}" {
                    start from = 1
                    items jq '.items[]' key jq '.id' {
                      store item
                      call doc(id = jq '.id')
                    }
                    next from = jq '.next'
                  }

                  get doc(id) "/doc/${id}" {
                    store document
                  }
                }
                """.formatted(host.url(ScriptedSource.NAME));
    }

    static String body(String specification, Map<String, String> parameters, Map<String, Object> arguments) {
        ObjectNode body = JSON.createObjectNode();
        body.put("specification", specification);
        body.set("parameters", JSON.valueToTree(parameters));
        body.set("arguments", JSON.valueToTree(arguments));
        return body.toString();
    }

    static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    JsonNode probed(String function, String body) {
        ResponseHelper<String> response = client.post(PROBE + "?function=" + function, body).expect200Ok();
        assertEquals("application/json", response.response().headers().firstValue("Content-Type").orElse(null));
        return json(response.body());
    }

    String refused(String query, String body) {
        ResponseHelper<String> response = client.post(PROBE + query, body).expect400BadRequest();
        JsonNode answer = json(response.body());
        assertEquals(List.of("message"), SpecificationAnswerTest.names(answer));
        return answer.get("message").textValue();
    }

    // the first page of the feed: one request, with the parameter the body gives, its answer whole, and nothing more:
    // no call of doc, no task, no topic
    @Test
    @Timeout(60)
    void thatTheFirstPageOfAFeedIsFetched() {
        source.script(_ -> Answer.json(LIST).header("X-Total", "40"));

        JsonNode answer = probed("page", body(text(), Map.of("token", TOKEN), Map.of()));

        assertEquals(List.of("function", "request", "response", "failure", "diagnostics"),
                SpecificationAnswerTest.names(answer));
        assertEquals("page", answer.get("function").textValue());
        assertTrue(answer.get("failure").isNull(), answer.get("failure")::toString);
        assertEquals(0, answer.get("diagnostics").size());
        assertEquals(List.of("GET /list?from=1"), source.lines());
        assertEquals("Bearer " + TOKEN, source.requests().getFirst().header("Authorization"));

        JsonNode request = answer.get("request");
        assertEquals(List.of("method", "url", "headers"), SpecificationAnswerTest.names(request));
        assertEquals("GET", request.get("method").textValue());
        assertEquals(host.url(ScriptedSource.NAME) + "/list?from=1", request.get("url").textValue());

        JsonNode response = answer.get("response");
        assertEquals(List.of("status", "finalUrl", "redirects", "headers", "contentType", "bytes", "truncated", "body",
                "bodyBase64"), SpecificationAnswerTest.names(response));
        assertEquals(200, response.get("status").intValue());
        assertEquals(host.url(ScriptedSource.NAME) + "/list?from=1", response.get("finalUrl").textValue());
        assertEquals(0, response.get("redirects").intValue());
        assertEquals("application/json", response.get("contentType").textValue());
        assertEquals(LIST.length(), response.get("bytes").intValue());
        assertFalse(response.get("truncated").booleanValue());
        assertEquals(LIST, response.get("body").textValue());
        assertTrue(response.get("bodyBase64").isNull());
        assertTrue(response.get("headers").toString().toLowerCase().contains("\"x-total\":[\"40\"]"),
                response.get("headers")::toString);

        // a parameter's value is what a task gives: it is in no part of the answer
        assertFalse(answer.toString().contains(TOKEN), "the answer shows no value of a parameter's header");
        assertFalse(client.get("/tasks").expect200Ok().body().contains("probe-endpoint"), "no task is made");
        assertFalse(client.get("/topics").expect200Ok().body().contains("probe-endpoint"), "no topic is made");
    }

    // the arguments are the function's parameters, and a feed's paging value the page asked for
    @Test
    @Timeout(60)
    void thatArgumentsAreGiven() {
        source.script(_ -> Answer.json("{}"));

        assertTrue(probed("doc", body(text(), Map.of(), Map.of("id", "A-9"))).get("failure").isNull());
        assertTrue(probed("page", body(text(), Map.of(), Map.of("from", 7))).get("failure").isNull());

        assertEquals(List.of("GET /doc/A-9", "GET /list?from=7"), source.lines());
    }

    // a body that is not text is given in base64, whole
    @Test
    @Timeout(60)
    void thatABodyThatIsNotTextIsGivenInBase64() {
        byte[] bytes = {(byte) 0x1f, (byte) 0x8b, 8, 0, (byte) 0xff, (byte) 0xfe, 0, 1};
        source.script(_ -> new Answer(200, "application/octet-stream", bytes, Duration.ZERO));

        JsonNode response = probed("page", body(text(), Map.of(), Map.of())).get("response");

        assertTrue(response.get("body").isNull());
        assertArrayEquals(bytes, Base64.getDecoder().decode(response.get("bodyBase64").textValue()));
        assertEquals(bytes.length, response.get("bytes").intValue());
        assertFalse(response.get("truncated").booleanValue());
    }

    // a body above the most the answer gives is cut, at a whole character, and says so with its full size
    @Test
    @Timeout(60)
    void thatALongBodyIsCut() {
        String long3 = "æøå€".repeat(150_000);
        int size = long3.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        assertTrue(size > ProbeAnswer.MOST_BODY);
        source.script(_ -> Answer.text(200, long3));

        JsonNode response = probed("page", body(text(), Map.of(), Map.of())).get("response");

        assertTrue(response.get("truncated").booleanValue());
        assertEquals(size, response.get("bytes").intValue());
        String given = response.get("body").textValue();
        assertTrue(long3.startsWith(given), "the body given is the start of the body");
        int givenBytes = given.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        assertTrue(givenBytes <= ProbeAnswer.MOST_BODY && givenBytes > ProbeAnswer.MOST_BODY - 4, () -> "" + givenBytes);
        assertTrue(response.get("bodyBase64").isNull());
    }

    // an answer the function does not accept is the probe's failure, in a 200: the request was made
    @Test
    @Timeout(60)
    void thatAFailureOfTheRequestIsInTheAnswer() {
        source.script(_ -> Answer.json(500, "{\"error\": \"down\"}"));

        JsonNode answer = probed("page", body(text(), Map.of("token", TOKEN), Map.of()));

        assertTrue(answer.get("response").isNull());
        assertTrue(answer.get("failure").textValue().contains("500"), answer.get("failure")::textValue);
        assertFalse(answer.toString().contains(TOKEN));
        assertEquals(List.of("GET /list?from=1"), source.lines());
    }

    // a text the check refuses: 400 and its diagnostics, as PUT /tasks gives them; nothing is sent
    @Test
    @Timeout(60)
    void thatATextWithErrorsIsRefusedWithItsDiagnostics() {
        source.script(_ -> Answer.json(LIST));

        ResponseHelper<String> response = client.post(PROBE + "?function=page",
                body(text().replace("uses api 1, jq 1", "uses api 1"), Map.of(), Map.of())).expect400BadRequest();

        JsonNode answer = json(response.body());
        assertEquals(List.of("diagnostics"), SpecificationAnswerTest.names(answer));
        assertTrue(answer.get("diagnostics").size() > 0);
        assertEquals(List.of(), source.lines());
    }

    // what a probe cannot do is told in a message, and nothing is sent
    @Test
    @Timeout(60)
    void thatWhatCannotBeProbedIsRefused() {
        source.script(_ -> Answer.json(LIST));
        String body = body(text(), Map.of(), Map.of());

        assertTrue(refused("", body).contains("'function'"));
        assertTrue(refused("?function=page&function=doc", body).contains("'function'"));
        assertTrue(refused("?function=nothing", body).contains("has no function 'nothing'"));
        assertTrue(refused("?function=doc", body).contains("takes the parameter id"));
        assertEquals("The body is not JSON", refused("?function=page", text()));
        assertTrue(refused("?function=page", "{\"specification\": 1}").contains("'specification'"));
        String other = refused("?function=page", "{\"specification\": \"x\", \"response\": {\"s3cr3t\": 1}}");
        assertTrue(other.contains("accepts no field"), other);
        assertFalse(other.contains("s3cr3t"), other);
        assertEquals(400, client.get(PROBE).response().statusCode(), "a probe is a POST");
        assertEquals(List.of(), source.lines());
    }
}
