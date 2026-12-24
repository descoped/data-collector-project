package io.descoped.dc.server.specification;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.server.SpecificationTexts;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code POST /specifications/dry-run}: one page of a specification tried against a saved response, with nothing sent
 * and nothing stored, answered as JSON; a text the check refuses is answered with its diagnostics, and what the dry run
 * cannot do with a message.
 */
@ExtendWith(TestServerExtension.class)
class DryRunEndpointTest {

    static final ObjectMapper JSON = new ObjectMapper();
    static final String DRY_RUN = "/specifications/dry-run";
    static final String SECRET = "s3cr3t-T0KEN-4711";

    @Inject
    TestServer server;

    @Inject
    TestClient client;

    static String body(String specification, int status, String contentType, String responseBody,
                       Map<String, Object> arguments) {
        return body(specification, status, contentType, responseBody, Map.of(), arguments);
    }

    static String body(String specification, int status, String contentType, String responseBody,
                       Map<String, String> parameters, Map<String, Object> arguments) {
        ObjectNode body = JSON.createObjectNode();
        body.put("specification", specification);
        ObjectNode response = body.putObject("response");
        response.put("status", status);
        response.putObject("headers").put("Content-Type", contentType);
        response.put("body", responseBody);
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

    JsonNode tried(String function, String body) {
        ResponseHelper<String> response = client.post(DRY_RUN + "?function=" + function, body).expect200Ok();
        assertEquals("application/json", response.response().headers().firstValue("Content-Type").orElse(null));
        return json(response.body());
    }

    static List<String> positions(JsonNode answer) {
        List<String> positions = new ArrayList<>();
        answer.get("items").forEach(item -> positions.add(item.get("position").textValue()));
        return positions;
    }

    // page-test.dc, the specification of the event feed (EventFeed), against a page of the feed, saved: ten entries,
    // each stored, each with the call of its event document told and not followed. The default of its parameter base
    // is a placeholder that is not a URL (http://0.0.0.0:PORT), so the dry run is given one, as a task gives it
    @Test
    @Timeout(60)
    void thatAPageOfPageTestIsTriedAgainstASavedFeed() throws IOException, InterruptedException {
        HttpResponse<String> feed;
        try (SourceHost host = EventFeed.serve(); HttpClient http = HttpClient.newHttpClient()) {
            feed = http.send(HttpRequest.newBuilder(URI.create(EventFeed.url(host, "/api/events?position=1&pageSize=10")))
                    .header("Accept", "application/xml").build(), HttpResponse.BodyHandlers.ofString());
        }
        assertEquals(200, feed.statusCode());
        String pageTest = Files.readString(SpecificationTexts.PAGE_TEST);

        JsonNode answer = tried("events", body(pageTest, 200,
                feed.headers().firstValue("Content-Type").orElseThrow(), feed.body(),
                Map.of("base", "http://page-test.example"), Map.of()));

        assertEquals("events", answer.get("function").textValue());
        assertEquals("GET", answer.get("request").get("method").textValue());
        assertEquals("http://page-test.example/api/events?position=1&pageSize=10",
                answer.get("request").get("url").textValue(), "the start of the feed");
        assertTrue(answer.get("request").get("auth").isNull(), "the page uses no login");
        JsonNode added = answer.get("request").get("defaultHeaders");
        assertTrue(added.get("User-Agent").textValue().startsWith("data-collector"), added::toString);
        assertEquals("gzip, deflate", added.get("Accept-Encoding").textValue(), added::toString);
        assertEquals(2, added.size(), "the source writes its own Accept, and no language is configured: " + added);
        assertTrue(answer.get("failure").isNull(), answer.get("failure")::toString);
        assertEquals(List.of("1", "2", "3", "4", "5", "6", "7", "8", "9", "10"), positions(answer));
        JsonNode first = answer.get("items").get(0);
        assertEquals("entry", first.get("stored").get(0).get("key").textValue());
        assertEquals("entry", first.get("stored").get(0).get("resourceType").textValue());
        assertTrue(first.get("stored").get(0).get("text").textValue().contains("<id>1</id>"),
                first.get("stored").get(0).toString());
        JsonNode call = first.get("calls").get(0);
        assertEquals("event", call.get("function").textValue());
        assertEquals("1001", call.get("arguments").get("id").textValue());
        assertEquals("http://page-test.example/api/events/1001?type=event", call.get("request").get("url").textValue());
        assertEquals("11", answer.get("next").textValue());
        assertFalse(answer.get("ends").booleanValue());
        String mark = answer.get("keptPage").textValue();
        assertTrue(mark.startsWith("{\"kind\":\"page\",\"key\":\"")
                        && mark.contains(",\"function\":\"events\",\"values\":\"")
                        && mark.endsWith("\",\"page\":1,\"next\":\"11\"}"),
                "the page mark: " + mark);
        assertTrue(answer.get("failure").isNull());
        assertEquals(0, answer.get("diagnostics").size());
    }

    // a feed read with jq, paged by its page number, against a saved JSON page, the paging value given: its items,
    // its next value, and that the feed goes on
    @Test
    @Timeout(60)
    void thatAJqPageIsTriedAgainstSavedJson() {
        String specification = """
                specification Companies "Collect the companies of a register" {
                  uses api 1, jq 1
                  topic "companies"

                  source "https://register.example.test/api" {
                    header accept = "application/json"
                  }

                  feed companies "/companies/?page=${page}&size=20" {
                    start page = 0
                    items jq '._embedded.companies[]' key jq '.number' {
                      store company
                    }
                    next page = jq '.page.number' + 1
                  }
                }
                """;
        String page = """
                {"_embedded": {"companies": [{"number": "910000001", "name": "A"},
                                             {"number": "910000002", "name": "B"}]},
                 "page": {"number": 4}}""";

        JsonNode answer = tried("companies", body(specification, 200, "application/json", page,
                Map.of("page", 4)));

        assertEquals("https://register.example.test/api/companies/?page=4&size=20",
                answer.get("request").get("url").textValue());
        assertEquals(List.of("910000001", "910000002"), positions(answer));
        assertEquals("{\"number\":\"910000001\",\"name\":\"A\"}",
                answer.get("items").get(0).get("stored").get(0).get("text").textValue());
        assertEquals("application/json", answer.get("items").get(0).get("stored").get(0).get("contentType").textValue());
        assertTrue(answer.get("next").isIntegralNumber(), "the next page is a JSON number");
        assertEquals(5, answer.get("next").longValue());
        assertFalse(answer.get("ends").booleanValue());
        assertTrue(answer.get("keptPage").textValue().contains("\"page\":4,\"next\":5"), answer.get("keptPage")::toString);
    }

    // a text the check refuses: 400 and its diagnostics, as PUT /tasks gives them, at their place in the text
    @Test
    @Timeout(60)
    void thatASpecificationWithAnErrorIsAnsweredWithItsDiagnostics() {
        String body = body(SpecificationAnswerTest.wrongCall(), 200, "application/json", "{}", Map.of());

        ResponseHelper<String> response = client.post(DRY_RUN + "?function=list", body).expect400BadRequest();

        JsonNode answer = json(response.body());
        assertEquals(List.of("diagnostics"), SpecificationAnswerTest.names(answer));
        JsonNode diagnostic = answer.get("diagnostics").get(0);
        assertEquals("spec.unknown-feature", diagnostic.get("code").textValue());
        assertEquals(2, diagnostic.get("line").intValue(), "sign 1 on the uses line");
        assertEquals(39, diagnostic.get("column").intValue());
    }

    // a parameter of the specification is given to the dry run as a task gives it, and the check reads it as the
    // type of its default; a name the specification has no parameter of is refused with variable.unknown-parameter
    @Test
    @Timeout(60)
    void thatAParameterGivenToTheDryRunIsChecked() {
        String specification = """
                specification GIVEN "a parameter given to the dry run" {
                  uses api 1, jq 1
                  topic "given"
                  parameter account = "none"

                  get list "https://source.test/list?account=${account}" {
                    items jq '.items[]' key jq '.id' {
                      store item
                    }
                  }
                }
                """;
        String page = """
                {"items": [{"id": "1"}]}""";

        JsonNode answer = tried("list", body(specification, 200, "application/json", page,
                Map.of("account", "a-1"), Map.of()));
        assertEquals("https://source.test/list?account=a-1", answer.get("request").get("url").textValue());
        assertEquals(List.of("1"), positions(answer));
        assertEquals("https://source.test/list?account=none",
                tried("list", body(specification, 200, "application/json", page, Map.of()))
                        .get("request").get("url").textValue(), "the parameter's default");

        ResponseHelper<String> refused = client.post(DRY_RUN + "?function=list",
                body(specification, 200, "application/json", page, Map.of("other", "a-1"), Map.of()))
                .expect400BadRequest();
        JsonNode diagnostic = json(refused.body()).get("diagnostics").get(0);
        assertEquals("variable.unknown-parameter", diagnostic.get("code").textValue());
    }

    // the limits that would hold for the host of the request: the text's block for the source's host, its limits for
    // block for the host of the files; no task runs on either host, so the limiter holds nothing for them (no state)
    // and the start is the text's, or the cap
    @Test
    @Timeout(60)
    void thatTheLimitsOfTheHostOfTheRequestAreShown() {
        String specification = """
                specification dry-limits "limits" {
                  uses api 1, jq 1
                  topic "dry-limits"
                  source "http://limits-dry.example" {
                    limits {
                      at most 2 at once
                      at most 4 per second
                      start with 1 at once
                      busy when status 420
                      blocked when status 451
                      blocked when body under 2 KB
                    }
                    limits for "http://files-dry.example" {
                      at most 1 at once
                    }
                  }

                  get list "/list" {
                    items jq '.items[]' key jq '.id' {
                      store item
                      call file(id = jq '.id')
                    }
                  }

                  get file(id) "http://files-dry.example/files/${id}" {
                    store file
                  }
                }
                """;

        JsonNode list = tried("list", body(specification, 200, "application/json", "{\"items\": [{\"id\": \"1\"}]}",
                Map.of())).get("limits");
        assertEquals("limits-dry.example", list.get("host").textValue());
        assertEquals(2, list.get("atOnce").intValue());
        assertEquals(250, list.get("spacingMillis").longValue());
        assertEquals(1, list.get("start").intValue());
        assertEquals("[420]", list.get("busyWhen").toString());
        assertEquals("[451]", list.get("blockedWhen").toString());
        assertEquals(2048, list.get("blockedUnderBytes").longValue());
        assertTrue(list.get("state").isNull(), "no task on the host");

        JsonNode file = tried("file", body(specification, 200, "application/json", "{}", Map.of("id", "1")))
                .get("limits");
        assertEquals("files-dry.example", file.get("host").textValue());
        assertEquals(1, file.get("atOnce").intValue());
        assertTrue(file.get("spacingMillis").isNull());
        assertEquals(1, file.get("start").intValue(), "a host with a cap at once starts at it");
        assertEquals("[]", file.get("busyWhen").toString());
        assertTrue(file.get("blockedUnderBytes").isNull());
    }

    // what the request lacks, and what the dry run cannot do, is answered with a message that shows no part of the body
    @Test
    @Timeout(60)
    void thatWhatCannotBeTriedIsAnsweredWithAMessage() {
        String specification = SpecificationAnswerTest.specification("paging", """
                feed loop "http://localhost/list?from=${from}" {
                  start from = get "http://localhost/first" jq '.first'
                  items jq '.items[]' key jq '.id' {
                    store item
                  }
                  next from = jq '.next'
                }
                """);
        String body = body(specification, 200, "application/json", "{}", Map.of());

        assertEquals("Give the id of the function to try, once, as the query parameter 'function'",
                message(client.post(DRY_RUN, body)));
        assertEquals("The start of the feed 'loop' is a request, and a dry run has one response, the page's: give the"
                + " paging value as the argument from", message(client.post(DRY_RUN + "?function=loop", body)));
        assertEquals("The body is not JSON", message(client.post(DRY_RUN + "?function=loop", "{\"" + SECRET)));
        assertEquals("'response' is missing, or is not an object",
                message(client.post(DRY_RUN + "?function=loop", "{\"specification\": \"" + SECRET + "\"}")));
    }

    static String message(ResponseHelper<String> response) {
        assertEquals(400, response.response().statusCode(), response.body());
        JsonNode answer = json(response.body());
        assertEquals(List.of("message"), SpecificationAnswerTest.names(answer));
        return answer.get("message").textValue();
    }

    // a header whose name is secret is masked in the answer; the log shows neither the body, nor the text, nor an
    // argument's value
    @Test
    @Timeout(60)
    void thatSecretsReachNeitherTheAnswerNorTheLog() {
        String specification = SpecificationAnswerTest.specification("secrets", """
                get start "http://localhost/start" {
                  call list(token = jq '.token')
                }

                get list(token) "http://localhost/list" {
                  header Authorization = "Bearer ${token}"
                  items jq '.items[]' key jq '.id' {
                    store item
                  }
                }
                """);
        String body = body(specification, 200, "application/json",
                "{\"items\": [{\"id\": \"1\", \"secret\": \"" + SECRET + "-body\"}]}", Map.of("token", SECRET));

        StringBuilder log = new StringBuilder();
        JsonNode answer = SpecificationAnswerTest.capturingTheLog(log, () -> tried("list", body));

        assertEquals("****", answer.get("request").get("headers").get("Authorization").get(0).textValue());
        assertFalse(answer.toString().contains(SECRET + "\""), "the argument's value is masked: " + answer);
        assertFalse(log.toString().contains(SECRET), log::toString);
        assertFalse(log.toString().contains("Bearer"), log::toString);
    }

    @Test
    void thatTheDryRunIsAuthenticated() throws IOException, InterruptedException {
        try (HttpClient http = HttpClient.newHttpClient()) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(server.testURL(DRY_RUN + "?function=list")))
                    .POST(HttpRequest.BodyPublishers.ofString(body(SpecificationAnswerTest.wrongCall(), 200,
                            "application/json", "{}", Map.of())));

            HttpResponse<String> without = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            HttpResponse<String> wrong = http.send(request.header("Authorization", "Bearer wrong-token").build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(401, without.statusCode());
            assertEquals("", without.body());
            assertEquals(401, wrong.statusCode());
            assertEquals("", wrong.body());
        }
    }
}
