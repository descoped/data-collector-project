package io.descoped.dc.server.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.test.client.ResponseHelper;
import io.descoped.dc.test.client.TestClient;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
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
import static org.junit.jupiter.api.Assertions.assertThrows;

/*
 * The settings of a task, the query parameters of PUT /tasks: limit, read-ahead and debug. What the request does not
 * give is the default of the server's configuration (data.collector.task.*). A setting that is not one, given twice
 * or with a value it does not take refuses the task with 400 and a message, and the body is not read.
 */
@ExtendWith(TestServerExtension.class)
class TaskSettingsTest {

    @Inject
    TestServer server;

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
        return assertThrows(IllegalArgumentException.class, () -> TaskSettings.of(parameters(nameAndValue))).getMessage();
    }

    @Test
    void thatTheParametersGiveTheSettings() {
        assertEquals(TaskSettings.DEFAULTS, TaskSettings.of(parameters()));
        assertEquals(new TaskSettings(499, 30, Boolean.TRUE),
                TaskSettings.of(parameters("limit", "499", "read-ahead", "30", "debug", "true")));
        assertEquals(new TaskSettings(null, 0, Boolean.FALSE), TaskSettings.of(parameters("read-ahead", "0", "debug", "false")));
    }

    @Test
    void thatAWrongSettingIsRefusedWithWhatItTakes() {
        assertEquals("A task has no setting 'until': it takes limit, read-ahead and debug", refusal("until", "1"));
        assertEquals("The setting limit is given more than once", refusal("limit", "1", "limit", "2"));
        assertEquals("The setting limit takes a whole number from 1", refusal("limit", "0"));
        assertEquals("The setting limit takes a whole number from 1", refusal("limit", "many"));
        assertEquals("The setting read-ahead takes a whole number from 0", refusal("read-ahead", "-1"));
        assertEquals("The setting debug takes true or false", refusal("debug", "yes"));
    }

    // PUT /tasks with a setting it does not take: 400, with the message, and no task
    @Test
    @Timeout(60)
    void thatATaskWithAWrongSettingIsRefused() throws Exception {
        String specification = """
                specification settings "settings" {
                  topic "settings"

                  get list "%s" {
                  }
                }
                """.formatted(server.testURL("/api/events?position=1&pageSize=1"));

        ResponseHelper<String> refused = client.put("/tasks?read-ahead=-1", specification).expect400BadRequest();
        JsonNode answer = JSON.readTree(refused.body());
        assertEquals(List.of("message"), answer.properties().stream().map(Map.Entry::getKey).toList());
        assertEquals("The setting read-ahead takes a whole number from 0", answer.get("message").textValue());

        client.put("/tasks?limit=1&read-ahead=0&debug=false", specification).expect201Created();
    }
}
