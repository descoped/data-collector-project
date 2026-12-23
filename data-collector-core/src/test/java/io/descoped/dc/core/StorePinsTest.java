package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.core.engine.RecordPosition;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what the engine stores and publishes (groups A and B of the engine inventory, and X5, X14, X32 of its
 * odd behaviours), written as text on EngineCase. Each pins what the engine does, also where that looks wrong; a test
 * of an odd behaviour carries the tag "odd" and names its id.
 *
 * A message of the rawdata store holds each content under its key and the manifest under "manifest.json": one entry
 * per content, with its metadata (content key, resource type, correlation id) and, for some, its state.
 */
class StorePinsTest {

    static final String TOPIC = "store";
    static final String PAGES_TOPIC = TOPIC + "-pages";
    static final String MANIFEST = "manifest.json";
    static final String METADATA = "metadata";
    static final String STATE = "state";
    static final String RESOURCE_TYPE = "resource-type";
    static final String CORRELATION_ID = "correlation-id";
    static final String DOCUMENT = "document";
    static final String ITEM = "item";
    static final String PART = "part";
    static final String LIST = "/list";
    static final ObjectMapper MAPPER = new ObjectMapper();

    // each manifest entry of a message by its content key
    static Map<String, JsonNode> manifest(Message message) throws IOException {
        Map<String, JsonNode> entries = new LinkedHashMap<>();
        for (JsonNode entry : MAPPER.readTree(message.text(MANIFEST))) {
            entries.put(entry.get(METADATA).get("content-key").asText(), entry);
        }
        return entries;
    }

    static List<String> keys(Message message) {
        return new ArrayList<>(message.contents().keySet());
    }

    // A5, A6, A7, A12, X14, X32: an item stores itself with state, and calls a function that stores its response with
    // state. The item is an entry with its state; the document is a document, and its state is dropped. Every
    // manifest entry has an empty text as its correlation id
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAStoreUnderACallDropsItsState() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> Answer.json(LIST.equals(request.path())
                    ? """
                    {"items": [{"id": "1"}]}"""
                    : """
                    {"document": 1}"""));
            Ending ending = engineCase.run("""
                    specification STORE "state" {
                      uses api 1, jq 1
                      topic "store"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          store item with {
                            a = "x"
                          }
                          call doc(id = jq '.id')
                        }
                      }

                      get doc(id) "https://source.test/doc/${id}" {
                        store document with {
                          b = "y"
                        }
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            Message message = engineCase.messages(TOPIC).getFirst();
            assertEquals(List.of(ITEM, DOCUMENT, MANIFEST), keys(message));
            assertEquals("{\"id\":\"1\"}", message.text(ITEM));
            assertEquals("{\"document\": 1}", message.text(DOCUMENT));
            Map<String, JsonNode> manifest = manifest(message);
            assertEquals("entry", manifest.get(ITEM).get(METADATA).get(RESOURCE_TYPE).asText());
            assertEquals("{\"a\":\"x\"}", manifest.get(ITEM).get(STATE).toString(), "the item keeps its state");
            assertEquals(DOCUMENT, manifest.get(DOCUMENT).get(METADATA).get(RESOURCE_TYPE).asText());
            assertNull(manifest.get(DOCUMENT).get(STATE), "the document's state is dropped");
            assertEquals("\"\"", manifest.get(ITEM).get(METADATA).get(CORRELATION_ID).toString(), "an empty text");
            assertEquals("\"\"", manifest.get(DOCUMENT).get(METADATA).get(CORRELATION_ID).toString(), "an empty text");
        }
    }

    // the manifest's request-duration-nano-time is the duration of the request in nanoseconds: a document whose source
    // answers after 300 ms gives at least 300,000,000 (it was given milliseconds)
    @Test
    @Timeout(60)
    void thatADocumentsDurationIsInNanoseconds() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> {
                if (LIST.equals(request.path())) {
                    return Answer.json("""
                            {"items": [{"id": "1"}]}""");
                }
                return Answer.json("""
                        {"document": 1}""").after(Duration.ofMillis(300));
            });
            Ending ending = engineCase.run("""
                    specification STORE "duration" {
                      uses api 1, jq 1
                      topic "store"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          call doc(id = jq '.id')
                        }
                      }

                      get doc(id) "https://source.test/doc/${id}" {
                        store document
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            long nanos = manifest(engineCase.messages(TOPIC).getFirst()).get(DOCUMENT).get(METADATA)
                    .get("request-duration-nano-time").asLong();
            assertTrue(nanos >= 300_000_000L, "at least 300 ms in nanoseconds: " + nanos);
            assertTrue(nanos < 60_000_000_000L, "less than the test's timeout: " + nanos);
        }
    }

    static final String PAGE_BODY = """
            {
              "items": [
                {"id": "1", "parts": [{"name": "a"}]}
              ]
            }""";

    // A8, X14: a store directly in an each, with no call, stores the response in scope, the page as the source sent
    // it, not the each's element nor the item; its state is dropped
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAStoreInAnEachWithoutACallStoresThePage() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> Answer.json(PAGE_BODY));
            Ending ending = engineCase.run("""
                    specification STORE "each" {
                      uses api 1, jq 1
                      topic "store"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          each jq '.parts[]' {
                            store part with {
                              c = "z"
                            }
                          }
                        }
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            Message message = engineCase.messages(TOPIC).getFirst();
            assertEquals(PAGE_BODY, message.text(PART));
            Map<String, JsonNode> manifest = manifest(message);
            assertEquals(DOCUMENT, manifest.get(PART).get(METADATA).get(RESOURCE_TYPE).asText());
            assertNull(manifest.get(PART).get(STATE));
        }
    }

    // A8, X12: after a call in the item, a store in an each stores the response of its own function, the list, not the
    // called function's
    @Test
    @Timeout(120)
    void thatAStoreInAnEachAfterACallStoresTheResponseOfItsOwnFunction() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> Answer.json(LIST.equals(request.path())
                    ? PAGE_BODY
                    : """
                    {"document": 1}"""));
            Ending ending = engineCase.run("""
                    specification STORE "each after a call" {
                      uses api 1, jq 1
                      topic "store"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          call doc(id = jq '.id')
                          each jq '.parts[]' {
                            store part
                          }
                        }
                      }

                      get doc(id) "https://source.test/doc/${id}" {
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            assertEquals(PAGE_BODY, engineCase.messages(TOPIC).getFirst().text(PART));
        }
    }

    // A18, X5: page 1 lists again the last position of page 0: the stream holds it twice, each with its own item
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAPositionAgainOnALaterPageIsPublishedAgain() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> Answer.json(switch (request.query("page")) {
                case "0" -> """
                        {"items": [{"id": "1", "v": "a"}, {"id": "2", "v": "b"}], "next": "1"}""";
                case "1" -> """
                        {"items": [{"id": "2", "v": "c"}, {"id": "3", "v": "d"}], "next": "2"}""";
                default -> """
                        {"items": []}""";
            }));
            Ending ending = engineCase.run("""
                    specification STORE "again" {
                      uses api 1, jq 1
                      topic "store"
                      parameter nextPage = "0"

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = "${nextPage}"
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                        next fromPage = jq '.next'
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(List.of("1", "2", "2", "3"), messages.stream().map(Message::position).toList());
            assertEquals(List.of("{\"id\":\"1\",\"v\":\"a\"}", "{\"id\":\"2\",\"v\":\"b\"}", "{\"id\":\"2\",\"v\":\"c\"}",
                    "{\"id\":\"3\",\"v\":\"d\"}"), messages.stream().map(message -> message.text(ITEM)).toList());
            assertEquals(List.of("0", "1"), engineCase.pages(TOPIC));
        }
    }

    // A19: an item whose key finds nothing (null) fails the run when it stores; the item before it is published.
    // One thread, so the item before it is done before it starts
    @Test
    @Timeout(120)
    void thatAnItemWithoutAKeyFailsTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of().configure("data.collector.worker.threads", "1")) {
            engineCase.source().script(request -> Answer.json("""
                    {"items": [{"id": "1"}, {"name": "no id"}, {"id": "3"}]}"""));
            Ending ending = engineCase.run("""
                    specification STORE "no key" {
                      uses api 1, jq 1
                      topic "store"

                      get list "https://source.test/list" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status());
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
            assertEquals(List.of("NullPointerException: position"), ending.causes());
        }
    }

    // A15: a gzip body that is not streamed is not unzipped: its split fails to parse it
    @Test
    @Timeout(120)
    void thatAGzipBodyThatIsNotStreamedIsNotUnzipped() throws Exception {
        ByteArrayOutputStream zipped = new ByteArrayOutputStream();
        try (GZIPOutputStream gzip = new GZIPOutputStream(zipped)) {
            gzip.write("""
                    {"items": [{"id": "1"}]}""".getBytes(StandardCharsets.UTF_8));
        }
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> new Answer(200, "application/json", zipped.toByteArray(), Duration.ZERO));
            Ending ending = engineCase.run("""
                    specification STORE "gzip" {
                      uses api 1, jq 1
                      topic "store"

                      get list "https://source.test/list.json.gz" {
                        items jq '.items[]' key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status());
            assertEquals(List.of(), engineCase.positions(TOPIC));
            // the 42 bytes of gzip, not the 24 of the JSON, and Jackson's failure by its class and place alone
            assertEquals(List.of("QueryException: Error parsing 42 bytes, application/json: JsonParseException at line 1,"
                    + " column 2"), ending.causes());
        }
    }

    // B9: a kept page whose items are read with json-items is kept with an empty body: the streamed response has
    // none. Its next is null, so the feed ends after it. Four threads: with json-items the page's thread waits for its
    // items and each item holds two threads (F21), so too few threads would hang the run
    @Test
    @Timeout(120)
    void thatAKeptPageReadWithJsonItemsHasAnEmptyBody() throws Exception {
        try (EngineCase engineCase = EngineCase.of().configure("data.collector.worker.threads", "4")) {
            engineCase.source().script(request -> Answer.json("""
                    [{"id": "1"}, {"id": "2"}]"""));
            Ending ending = engineCase.run("""
                    specification STORE "json-items" {
                      uses api 1, jq 1
                      topic "store"
                      parameter nextPage = "0"
                      parameter none     = setting 'none'

                      feed loop "https://source.test/items?page=${fromPage}" {
                        start fromPage = "${nextPage}"
                        items json-items key jq '.id' {
                          store item
                        }
                        next fromPage = none
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            assertEquals(List.of("1", "2"), engineCase.positions(TOPIC));
            Message page = engineCase.messages(PAGES_TOPIC).stream()
                    .filter(message -> RecordPosition.PAGE.equals(RecordPosition.parse(message.position()).kind()))
                    .findFirst().orElseThrow();
            assertEquals(List.of("0"), engineCase.pages(TOPIC));
            assertArrayEquals(new byte[0], page.contents().get("page"));
            assertTrue(page.contents().containsKey(MANIFEST));
        }
    }

    // json-items returns each object of an array: an element that is no object fails the step, 
    // by its index and its kind
    // alone, so the list does not end at it as if the array did, and its end is not written
    @Test
    @Timeout(120)
    void thatJsonItemsFailsAtAnElementThatIsNoObject() throws Exception {
        try (EngineCase engineCase = EngineCase.of().configure("data.collector.worker.threads", "4")) {
            engineCase.source().script(request -> Answer.json("""
                    [{"id": "1"}, null, {"id": "2"}]"""));
            Ending ending = engineCase.run("""
                    specification STORE "json-items" {
                      uses api 1, jq 1
                      topic "store"

                      get items "https://source.test/items" {
                        items json-items key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(RunStatus.FAILED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("QueryException: json-items returns each object of a JSON array: the element at index"
                    + " 1 is a null"), ending.causes());
            assertTrue(engineCase.messages(PAGES_TOPIC).stream()
                    .noneMatch(message -> RecordPosition.END.equals(RecordPosition.parse(message.position()).kind())),
                    "the list has no end");
        }
    }

    // N5: a list split into entries in a feed; each entry stores its item, not the whole answer. X14: what a store
    // stores depends on the path to it. A function with items called from an item the text cannot say
    // (check.nested-items)
    @Test
    @Tag("odd")
    @Timeout(120)
    void thatAStoreInAFeedStoresTheItem() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(request -> "/n5/list".equals(request.path())
                    ? Answer.json("""
                    {"items": [{"id": "1001"}, {"id": "1002"}]}""")
                    : Answer.json(404, """
                    {"error": "not found"}"""));
            Ending ending = engineCase.run("""
                    specification SHAPES "list in a feed" {
                      uses api 1, jq 1
                      topic "n5-feed"

                      feed loop "https://source.test/n5/list?page=${fromPage}" {
                        start fromPage = 0
                        items jq '.items[]' key jq '.id' {
                          store entry
                        }
                        next fromPage = jq '.next'
                      }
                    }
                    """);

            assertEquals(RunStatus.COMPLETED, ending.status());
            assertEquals(List.of("GET /n5/list?page=0"), engineCase.source().lines());
            List<Message> messages = engineCase.messages("n5-feed");
            assertEquals(List.of("1001", "1002"), messages.stream().map(Message::position).toList());
            assertEquals(List.of("{\"id\":\"1001\"}", "{\"id\":\"1002\"}"), messages.stream().map(message -> message.text("entry")).toList(),
                    "each entry is its item");
            assertTrue(messages.stream().allMatch(message -> message.text(MANIFEST).contains("\"resource-type\":\"entry\"")),
                    () -> "the manifest names the item as the entry: " + messages.getFirst().text(MANIFEST));
        }
    }
}
