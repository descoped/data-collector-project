package io.descoped.dc.server.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.source.EventFeed;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * The query parameters of PUT /tasks: the settings of a task, limit, read-ahead and debug, and every other name a
 * value for a parameter of the specification. What the request does not give is the default of the server's
 * configuration (data.collector.task.*), or the parameter's default. A setting given twice or with a value it does not
 * take refuses the task with 400 and a message, and the body is not read; a parameter the specification does not have,
 * or a value its type does not take, refuses it with 400 and the check's diagnostics.
 */
@ExtendWith(TestServerExtension.class)
class TaskSettingsTest {

    final SourceHost feed = EventFeed.serve();

    @AfterEach
    void stopTheFeed() {
        feed.close();
    }

    @Inject
    TestClient client;

    static final ObjectMapper JSON = new ObjectMapper();

    static Map<String, Deque<String>> parameters(String... nameAndValue) {
        Map<String, Deque<String>> parameters = new TreeMap<>();
        for (int i = 0; i < nameAndValue.length; i += 2) {
            parameters.computeIfAbsent(nameAndValue[i], _ -> new ArrayDeque<>()).add(nameAndValue[i + 1]);
        }
        return parameters;
    }

    static String refusal(String... nameAndValue) {
        Map<String, Deque<String>> parameters = parameters(nameAndValue);
        return assertThrows(IllegalArgumentException.class, () -> TaskSettings.of(parameters)).getMessage();
    }

    @Test
    void thatTheParametersGiveTheSettings() {
        assertEquals(TaskSettings.DEFAULTS, TaskSettings.of(parameters()));
        assertEquals(new TaskSettings(499, 30, Boolean.TRUE, Map.of(), null),
                TaskSettings.of(parameters("limit", "499", "read-ahead", "30", "debug", "true")));
        assertEquals(new TaskSettings(null, null, null, Map.of(), "site-2026-12-01"),
                TaskSettings.of(parameters("previous", "site-2026-12-01")));
        assertEquals(new TaskSettings(null, 0, Boolean.FALSE, Map.of(), null),
                TaskSettings.of(parameters("read-ahead", "0", "debug", "false")));
    }

    // every name that is not a setting is a parameter of the specification, its value as text
    @Test
    void thatEveryOtherNameGivesAParameter() {
        assertEquals(new TaskSettings(5, null, null, Map.of("event", "fastsatt", "until", "${x}"), null),
                TaskSettings.of(parameters("event", "fastsatt", "limit", "5", "until", "${x}")));
        assertEquals("The parameter event is given more than once", refusal("event", "a", "event", "b"));
    }

    @Test
    void thatAWrongSettingIsRefusedWithWhatItTakes() {
        assertEquals("The setting limit is given more than once", refusal("limit", "1", "limit", "2"));
        assertEquals("The setting limit takes a whole number from 1", refusal("limit", "0"));
        assertEquals("The setting limit takes a whole number from 1", refusal("limit", "many"));
        assertEquals("The setting read-ahead takes a whole number from 0", refusal("read-ahead", "-1"));
        assertEquals("The setting debug takes true or false", refusal("debug", "yes"));
        assertEquals("The setting previous is given more than once", refusal("previous", "a", "previous", "b"));
    }

    // PUT /tasks with a setting it does not take: 400, with the message, and no task
    @Test
    @Timeout(60)
    void thatATaskWithAWrongSettingIsRefused() throws Exception {
        String specification = """
                specification settings "settings" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "settings"

                  get list "%s" {
                  }
                }
                """.formatted(EventFeed.url(feed, "/api/events?position=1&pageSize=1"));

        ResponseHelper<String> refused = client.put("/tasks?read-ahead=-1", specification).expect400BadRequest();
        JsonNode answer = JSON.readTree(refused.body());
        assertEquals(List.of("message"), answer.properties().stream().map(Map.Entry::getKey).toList());
        assertEquals("The setting read-ahead takes a whole number from 0", answer.get("message").textValue());
        JsonNode noCrawl = JSON.readTree(client.put("/tasks?previous=earlier", specification).expect400BadRequest()
                .body());
        assertEquals("The setting previous is a crawl's: the specification crawls nothing",
                noCrawl.get("message").textValue());

        client.put("/tasks?limit=1&read-ahead=0&debug=false", specification).expect201Created();
    }

    // PUT /tasks with a name the specification has no parameter of, or a value the parameter's type does not take:
    // 400, with the check's diagnostic, which does not show the value; with a value it takes, the task runs
    @Test
    @Timeout(60)
    void thatATaskWithAWrongParameterIsRefused() throws Exception {
        String specification = """
                specification parameters "parameters" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "parameters-${pages}"
                  parameter pages = 1

                  get list "%s" {
                  }
                }
                """.formatted(EventFeed.url(feed, "/api/events?position=1&pageSize=1"));

        JsonNode unknown = JSON.readTree(client.put("/tasks?until=1", specification).expect400BadRequest().body());
        assertEquals("variable.unknown-parameter", unknown.get("diagnostics").get(0).get("code").textValue());
        JsonNode typed = JSON.readTree(client.put("/tasks?pages=s3cr3t", specification).expect400BadRequest().body());
        JsonNode diagnostic = typed.get("diagnostics").get(0);
        assertEquals("variable.parameter-type", diagnostic.get("code").textValue());
        assertFalse(typed.toString().contains("s3cr3t"), typed::toString);

        client.put("/tasks?pages=2", specification).expect201Created();
    }

    // PUT /tasks with a value that makes the topic no topic name, or a default of null that the topic reads: 400 with
    // a message that names the topic and does not show the value, and no task
    @Test
    @Timeout(60)
    void thatATaskWhoseTopicIsNoTopicNameIsRefused() throws Exception {
        String specification = """
                specification topics "topics" {
                  uses api 1, jq 1, xpath 1, regex 1
                  topic "topics-${event}"
                  parameter event = "utkast"
                  parameter none  = setting 'none'

                  get list "%s" {
                  }
                }
                """.formatted(EventFeed.url(feed, "/api/events?position=1&pageSize=1"));

        JsonNode invalid = JSON.readTree(client.put("/tasks?event=a/b", specification).expect400BadRequest().body());
        assertEquals("The topic, filled in with the values of the parameters, is not a topic name the content store"
                + " takes, or its page topic (the topic with \"-pages\" after it) is not", invalid.get("message").textValue());
        assertFalse(invalid.toString().contains("a/b"), invalid::toString);

        // a run writes the page topic too, six characters more: 95 characters are refused as 101 would be (dup-2)
        JsonNode tooLong = JSON.readTree(client.put("/tasks?event=" + "a".repeat(95 - "topics-".length()), specification)
                .expect400BadRequest().body());
        assertEquals(invalid.get("message").textValue(), tooLong.get("message").textValue());

        JsonNode nothing = JSON.readTree(client.put("/tasks",
                specification.replace("${event}", "${none}")).expect400BadRequest().body());
        assertEquals("The name none in topic is null: a null cannot be written into a string",
                nothing.get("message").textValue());
    }
}
