package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import io.descoped.service.provider.api.ProviderConfigurator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Whole runs, written as text (EngineCase) against the scripted source: the state a store fills for each item (AddContentHandlerTest), a request made by each
 * item of a streamed page (NestedRequestBodyHandlerTest), a refused connection (OperationHandlerTest) and a gzip page
 * read with json-items (JsonTokenTest).
 */
@ExtendWith(TestServerExtension.class)
class RunPinsTest {

    static final String TOPIC = "topic";
    static final String MANIFEST = "manifest.json";
    static final String EVENTS = "/events";
    static final String JSON = "application/json";
    static final String ACCEPT = "Accept";
    static final ObjectMapper MAPPER = new ObjectMapper();

    @Inject
    TestServer testServer;

    // the entries 1 to n as a JSON list, each with its event id (its id + 1000)
    static String entries(int n) {
        return IntStream.rangeClosed(1, n)
                .mapToObj(id -> "{\"id\":\"" + id + "\",\"event-id\":\"" + (id + 1000) + "\"}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    static byte[] gzip(String text) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream out = new GZIPOutputStream(bytes)) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
        return bytes.toByteArray();
    }

    static List<String> range(int first, int last) {
        return IntStream.rangeClosed(first, last).mapToObj(String::valueOf).toList();
    }

    // the state of a store is filled for each item: a value that reads the item's position (the variable of its key)
    // has the item's value, and an expression that gives a number is stored as its text (a state value of the text is
    // a template). The manifest of each message
    // holds the state of its item
    @Test
    @Timeout(120)
    void thatTheStateOfAStoreIsFilledForEachItem() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.xml(
                    "<feed><entry><id>1</id></entry><entry><id>2</id></entry><entry><id>3</id></entry></feed>"));
            engineCase.settings().header(ACCEPT, "application/xml");
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification test "page" {
                      uses api 1, xpath 1
                      topic "topic"

                      get page "https://source.test/events?position=1&pageSize=3" {
                        items xpath '/feed/entry' key xpath '/entry/id' {
                          store entry with {
                            key      = "key-${key}"
                            constant = 10
                          }
                        }
                      }
                    }
                    """).status());

            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(range(1, 3), messages.stream().map(Message::position).toList());
            for (Message message : messages) {
                JsonNode state = MAPPER.readTree(message.text(MANIFEST)).get(0).get("state");
                assertEquals("{\"key\":\"key-" + message.position() + "\",\"constant\":\"10\"}", state.toString());
            }
        }
    }

    // the page is streamed to a file and read with json-items while each item makes a request of its own; the item's
    // request reads its own response and keeps out of the page's file (#47): each event document is stored as the
    // source sent it
    @Test
    @Timeout(120)
    void thatAnItemsRequestKeepsOutOfTheStreamedPagesFile() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> EVENTS.equals(request.path())
                    ? Answer.json(entries(10))
                    : Answer.json("{\"event\": \"" + request.path().substring(EVENTS.length() + 1) + "\"}"));
            engineCase.settings().header(ACCEPT, JSON);
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification test "page" {
                      uses api 1, jq 1
                      topic "topic"

                      get page "https://source.test/events?position=1&pageSize=10" {
                        items json-items key jq '.id' {
                          store entry
                          call event-doc(eventId = jq '.["event-id"]')
                        }
                      }

                      get event-doc(eventId) "https://source.test/events/${eventId}?type=event" {
                        accept 200..299
                        store event-doc
                      }
                    }
                    """).status());

            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(range(1, 10), messages.stream().map(Message::position).toList());
            for (Message message : messages) {
                int id = Integer.parseInt(message.position());
                assertEquals("{\"id\":\"" + id + "\",\"event-id\":\"" + (id + 1000) + "\"}", message.text("entry"));
                assertEquals("{\"event\": \"" + (id + 1000) + "\"}", message.text("event-doc"));
            }
            TreeSet<String> expected = IntStream.rangeClosed(1001, 1010).mapToObj(id -> "GET /events/" + id + "?type=event")
                    .collect(Collectors.toCollection(TreeSet::new));
            expected.add("GET /events?position=1&pageSize=10");
            assertEquals(expected, lines(engineCase.source().requests()));
            assertEquals(11, engineCase.source().requests().size());
        }
    }

    // nothing listens on port 1 of the loopback address, so the connection is refused on each try; with one try the
    // run fails with the refusal as the cause of "No response received"
    @Test
    @Timeout(120)
    void thatARefusedConnectionFailsAfterTheConfiguredRetries() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings()
                    .configure("data.collector.http.request.retryCount", "1")
                    .configure("data.collector.http.request.napOnRetryInMillis", "10");
            Ending ending = engineCase.run("""
                    specification test "page" {
                      uses api 1
                      topic "topic"

                      get page "http://127.0.0.1:1/" {
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status());
            assertTrue(ending.causes().getFirst().startsWith("IllegalStateException: No response received"), ending.causes()::toString);
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith("ConnectException")), ending.causes()::toString);
        }
    }

    // a gzip page read with json-items is unzipped before it is split (A14): each item is stored as JSON
    @Test
    @Timeout(120)
    void thatAGzipPageReadWithJsonItemsIsUnzippedAndSplit() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            byte[] page = gzip(entries(10));
            engineCase.source().script(request -> new Answer(200, JSON, page, Duration.ZERO));
            engineCase.settings().header(ACCEPT, JSON).parameter("fromPosition", 1);
            assertEquals(Status.COMPLETED, engineCase.run("""
                    specification test "getPage" {
                      uses api 1, jq 1
                      topic "topic"
                      parameter fromPosition = 0

                      get page "https://source.test/events?gzip=true&position=${fromPosition}&pageSize=10" {
                        items json-items key jq '.id' {
                          store entry
                        }
                      }
                    }
                    """).status());

            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(range(1, 10), messages.stream().map(Message::position).toList());
            assertEquals("{\"id\":\"3\",\"event-id\":\"1003\"}", messages.get(2).text("entry"));
            assertEquals(List.of("GET /events?gzip=true&position=1&pageSize=10"), engineCase.source().lines());
        }
    }

    // the whole download of enhetsregisteret, from the real service, read with json-items: a live test, run by -P live.
    // More than a million entries: the run writes to the store that drops what it is given, since the case's own
    // store keeps every entry in memory, which the test JVM does not have
    @Tag("live")
    @Test
    @Timeout(3600)
    void thatTheBrregDownloadIsReadWithJsonItems() throws Exception {
        // the store first, so it is closed last: the case stops a run that still writes before its store closes
        try (ContentStore dropping = ProviderConfigurator.configure(ContentStoreInitializer.class, "discarding", Map.of());
             EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.settings()
                    .configure("data.collector.http.client.timeout.seconds", "3600")
                    .configure("data.collector.http.request.timeout.seconds", "3600");
            EngineCase.Run run = engineCase.start("""
                    specification test "getPage" {
                      uses api 1, jq 1
                      topic "topic"

                      get page "https://data.brreg.no/enhetsregisteret/api/enheter/lastned" {
                        items json-items key jq '.organisasjonsnummer' {
                          store entry
                        }
                      }
                    }
                    """, dropping);
            run.thread().join(Duration.ofSeconds(3500).toMillis());
            Ending ending = run.awaitEnd();
            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertNotNull(dropping.lastPosition(TOPIC), "the download holds entries");
        }
    }

    // the client asks the source to upgrade to HTTP/2 (h2c) on a plain http connection, unless the configuration
    // holds it to HTTP/1.1 (F18; WorkerTest#thatBuilderAppliesHttpAndThreadConfiguration reads the client's version)
    @Test
    @Timeout(120)
    void thatTheClientAsksForHttp2UnlessHeldToHttp11() throws Exception {
        String text = """
                specification test "page" {
                  uses api 1
                  topic "topic"

                  get page "https://source.test/page" {
                  }
                }
                """;
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("{}"));
            assertEquals(Status.COMPLETED, engineCase.run(text).status());
            engineCase.settings().configure("data.collector.http.version", "http_1_1");
            assertEquals(Status.COMPLETED, engineCase.run(text).status());

            List<Received> requests = engineCase.source().requests();
            assertEquals("h2c", requests.getFirst().header("Upgrade"), "HTTP/2 by default");
            assertNull(requests.get(1).header("Upgrade"), "HTTP/1.1 when configured");
        }
    }

    // the event documents of a run are asked for in no fixed order: their set
    static TreeSet<String> lines(List<Received> requests) {
        return requests.stream().map(Received::line).collect(Collectors.toCollection(TreeSet::new));
    }
}
