package io.descoped.dc.core;

import io.descoped.dc.core.EngineCase.Ending;
import io.descoped.dc.core.EngineCase.Message;
import io.descoped.dc.core.EngineCase.Status;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.ScriptedSource.Answer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import javax.inject.Inject;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what today's engine does with the body of an answer (inventory groups F and G): a content encoding, a
 * charset, an empty body, a body that is not what the query language reads, a large body (10 MB) split with each
 * kind of split, and the streamed splits json-items and xml-items. What the engine holds in memory is not visible
 * here; that the run completes and what it writes is.
 *
 * A streamed body is left in the temporary directory (X4, pinned in LeftBehindPinsTest); each test deletes the files
 * its runs left, so it does not add to the directory.
 */
@ExtendWith(TestServerExtension.class)
class RequestBodyPinsTest {

    static final String TOPIC = "bodies";
    static final String CONTENT_ENCODING = "Content-Encoding";
    static final String ID = "jq '.id'";
    static final String PAGE_REQUEST = "GET /items";
    static final String MANIFEST = "manifest.json";
    static final String XML = "application/xml";
    static final String JSON = "application/json";
    static final String ITEM = "item";
    static final String ITEMS = "jq '.items[]'";
    static final String JSON_ITEMS = "json-items";
    static final String XML_ITEMS = "xml-items";
    static final String ONE_ITEM = """
            [{"id": "1"}]""";
    static final String PAGE_OF_ONE = """
            {"items": [{"id": "1"}]}""";
    static final String JSON_PARSE_EXCEPTION = "JsonParseException: ";

    // a GET of a page, split by the first blank and keyed by the second; each item is stored
    static final String SPECIFICATION = """
            specification bodies "bodies" {
              topic "bodies"

              get list "https://source.test/items" {
                items %s key %s {
                  store item
                }
              }
            }
            """;

    @Inject
    TestServer testServer;

    Set<Path> tempFiles;
    final List<byte[]> served = new ArrayList<>();

    @BeforeEach
    void snapshot() {
        tempFiles = LeftBehindFiles.snapshot();
    }

    @AfterEach
    void deleteWhatTheRunsLeft() {
        // an empty body is never streamed to a file, and would match any empty file
        served.stream().filter(body -> body.length > 0).forEach(body -> LeftBehindFiles.deleteHolding(tempFiles, body));
    }

    // a run whose source answers every request with the body; the body is kept, so its file can be deleted
    Ending run(EngineCase engineCase, String contentType, byte[] body, String split, String key) throws InterruptedException {
        served.add(body);
        engineCase.source().script(request -> new Answer(200, contentType, body, Duration.ZERO));
        return engineCase.run(SPECIFICATION.formatted(split, key));
    }

    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    static byte[] gzip(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream zipped = new GZIPOutputStream(out)) {
            zipped.write(bytes);
        }
        return out.toByteArray();
    }

    static byte[] deflate(byte[] bytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflated = new DeflaterOutputStream(out)) {
            deflated.write(bytes);
        }
        return out.toByteArray();
    }

    // ---- content encodings ----

    // A15: a gzip body split with jq is not unzipped, whatever the Content-Encoding says (the client does not
    // decode): the split fails on the gzip bytes, once (a split is not an attempt of the request)
    @Test
    @Timeout(60)
    void thatAGzipBodySplitWithJqIsNotUnzipped() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().answerHeaders(request -> Map.of(CONTENT_ENCODING, "gzip"));
            Ending ending = run(engineCase, JSON, gzip(utf8(PAGE_OF_ONE)), ITEMS, ID);

            assertEquals(Status.FAILED, ending.status());
            assertTrue(ending.causes().getFirst().startsWith("RuntimeException: com.fasterxml.jackson.core.JsonParseException: Illegal character ((CTRL-CHAR, code 31))"),
                    ending.causes()::toString);
            assertEquals(List.of(PAGE_REQUEST), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // A14: a gzip body read with json-items is unzipped, by its first bytes, and split; the manifest keeps the
    // answer's headers, the Content-Encoding too
    @Test
    @Timeout(60)
    void thatAGzipBodyReadWithJsonItemsIsUnzipped() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().answerHeaders(request -> Map.of(CONTENT_ENCODING, "gzip"));
            Ending ending = run(engineCase, JSON, gzip(utf8(ONE_ITEM)), JSON_ITEMS, ID);

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(1, messages.size());
            assertEquals("{\"id\":\"1\"}", messages.getFirst().text(ITEM));
            assertTrue(messages.getFirst().text(MANIFEST).contains("\"content-encoding\":\"gzip\""), () -> messages.getFirst().text(MANIFEST));
        }
    }

    // a deflate body is not inflated, by the client or by json-items: the split fails on its bytes
    @Test
    @Timeout(60)
    void thatADeflateBodyIsNotInflated() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().answerHeaders(request -> Map.of(CONTENT_ENCODING, "deflate"));
            Ending ending = run(engineCase, JSON, deflate(utf8(ONE_ITEM)), JSON_ITEMS, ID);

            assertEquals(Status.FAILED, ending.status());
            assertTrue(ending.causes().stream().anyMatch(cause -> cause.startsWith(JSON_PARSE_EXCEPTION)), ending.causes()::toString);
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }

    // ---- charsets ----

    // a body is read as UTF-8 whatever charset its Content-Type names: a UTF-8 body declared ISO-8859-1 is split
    // and stored as UTF-8, and an ISO-8859-1 body fails the split, declared or not
    @ParameterizedTest
    @CsvSource({
            "UTF-8, application/json; charset=ISO-8859-1, true",
            "ISO-8859-1, application/json; charset=ISO-8859-1, false",
            "ISO-8859-1, application/json, false"})
    @Timeout(60)
    void thatABodyIsReadAsUtf8WhateverItsCharset(String charset, String contentType, boolean read) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            byte[] body = """
                    {"items": [{"id": "1", "name": "æøå"}]}""".getBytes(Charset.forName(charset));
            Ending ending = run(engineCase, contentType, body, ITEMS, ID);

            assertEquals(read ? Status.COMPLETED : Status.FAILED, ending.status(), ending.causes()::toString);
            if (read) {
                assertEquals("{\"id\":\"1\",\"name\":\"æøå\"}", engineCase.messages(TOPIC).getFirst().text(ITEM));
            } else {
                assertTrue(ending.causes().getFirst().contains("JsonParseException: Invalid UTF-8 middle byte 0xf8"), ending.causes()::toString);
            }
        }
    }

    // A10: an answer without a Content-Type is split as any other; the manifest's content-type is
    // application/octet-stream
    @Test
    @Timeout(60)
    void thatABodyWithoutAContentTypeIsStoredAsOctetStream() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Ending ending = run(engineCase, null, utf8(PAGE_OF_ONE), ITEMS, ID);

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            String manifest = engineCase.messages(TOPIC).getFirst().text(MANIFEST);
            assertTrue(manifest.contains("\"content-type\":\"application/octet-stream\""), manifest);
        }
    }

    // ---- bodies the query language cannot read ----

    // X27, D20: jq reads an object at the top: an empty body, a body that is not JSON and a top-level array each
    // fail the split, and the run, once
    static Stream<Arguments> bodiesJqCannotRead() {
        return Stream.of(
                Arguments.of("", "ClassCastException: class com.fasterxml.jackson.databind.node.MissingNode cannot be cast to class com.fasterxml.jackson.databind.node.ObjectNode"),
                Arguments.of("<a>1</a>", "RuntimeException: com.fasterxml.jackson.core.JsonParseException: Unexpected character ('<' (code 60))"),
                Arguments.of(ONE_ITEM, "ClassCastException: class com.fasterxml.jackson.databind.node.ArrayNode cannot be cast to class com.fasterxml.jackson.databind.node.ObjectNode"));
    }

    @ParameterizedTest
    @MethodSource("bodiesJqCannotRead")
    @Tag("odd")
    @Timeout(60)
    void thatABodyJqCannotReadFailsTheRun(String body, String failure) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Ending ending = run(engineCase, JSON, utf8(body), ITEMS, ID);

            assertEquals(Status.FAILED, ending.status());
            assertTrue(ending.causes().getFirst().startsWith(failure), ending.causes()::toString);
            assertEquals(List.of(PAGE_REQUEST), engineCase.source().lines());
        }
    }

    // a body XPath cannot read, empty or JSON, fails the split, and the run, once
    static Stream<Arguments> bodiesXPathCannotRead() {
        return Stream.of(
                Arguments.of("", "QueryException: Error parsing 0 bytes", "SAXParseException: Premature end of file."),
                Arguments.of("{\"a\": 1}", "QueryException: Error parsing 8 bytes", "SAXParseException: Content is not allowed in prolog."));
    }

    @ParameterizedTest
    @MethodSource("bodiesXPathCannotRead")
    @Timeout(60)
    void thatABodyXPathCannotReadFailsTheRun(String body, String failure, String cause) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Ending ending = run(engineCase, XML, utf8(body), "xpath '/feed/entry'", "xpath '/entry/id'");

            assertEquals(Status.FAILED, ending.status());
            assertEquals(List.of(failure, cause), ending.causes());
            assertEquals(List.of(PAGE_REQUEST), engineCase.source().lines());
        }
    }

    // ---- large bodies ----

    static final int LARGE = 10_000;
    static final String FILLER = "x".repeat(1000);

    static String largeJsonItems() {
        return IntStream.range(0, LARGE)
                .mapToObj(i -> "{\"id\": \"" + i + "\", \"f\": \"" + FILLER + "\"}")
                .collect(Collectors.joining(",", "[", "]"));
    }

    static String largeXml() {
        return IntStream.range(0, LARGE)
                .mapToObj(i -> "<entry><id>" + i + "</id><f>" + FILLER + "</f></entry>")
                .collect(Collectors.joining("", "<feed>", "</feed>"));
    }

    // J3, J1: a body of 10 MB (10 000 items of 1 KB) is split by each kind of split and every item is published, in
    // order, compact; the run completes
    @ParameterizedTest
    @CsvSource({"jq, true", "json-items, true", "xpath, false", "xml-items, false"})
    @Timeout(120)
    void thatABodyOfTenMegabytesIsSplitAndEveryItemPublished(String split, boolean json) throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            String items = largeJsonItems();
            byte[] body = json ? utf8("jq".equals(split) ? "{\"items\": " + items + "}" : items) : utf8(largeXml());
            assertTrue(body.length > 10_000_000, "the body is larger than 10 MB");
            String query = switch (split) {
                case "jq" -> ITEMS;
                case "xpath" -> "xpath '/feed/entry'";
                default -> split;
            };
            Ending ending = run(engineCase, json ? JSON : XML, body, query, json ? ID : "xpath '/entry/id'");

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(IntStream.range(0, LARGE).mapToObj(String::valueOf).toList(), messages.stream().map(Message::position).toList());
            String last = messages.getLast().text(ITEM);
            assertEquals(json ? "{\"id\":\"9999\",\"f\":\"" + FILLER + "\"}"
                    : "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"no\"?><entry><id>9999</id><f>" + FILLER + "</f></entry>", last);
        }
    }

    // ---- the streamed splits ----

    // F23: json-items reads a top-level array of objects and stops at the first element that is not an object
    @Test
    @Timeout(60)
    void thatJsonItemsStopsAtTheFirstElementThatIsNotAnObject() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Ending ending = run(engineCase, JSON, utf8("""
                    [{"id": "1"}, 2, {"id": "3"}]"""), JSON_ITEMS, ID);

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(List.of("1"), engineCase.positions(TOPIC));
        }
    }

    // F24, section 5 (xml-items in a whole run): each child element of the root is an item, which carries the root's
    // namespace declarations; it is stored with an XML declaration
    @Test
    @Timeout(60)
    void thatXmlItemsGivesEachChildOfTheRootWithTheRootsNamespaces() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            Ending ending = run(engineCase, XML, utf8("""
                    <feed xmlns="urn:a" xmlns:b="urn:b"><entry><id>1</id></entry><b:entry><id>2</id></b:entry></feed>"""),
                    XML_ITEMS, "xpath '/*/*[local-name()=\"id\"]'");

            assertEquals(Status.COMPLETED, ending.status(), ending.causes()::toString);
            List<Message> messages = engineCase.messages(TOPIC);
            assertEquals(List.of("1", "2"), messages.stream().map(Message::position).toList());
            assertEquals("""
                    <?xml version="1.0" encoding="UTF-8" standalone="no"?><entry xmlns="urn:a" xmlns:b="urn:b"><id>1</id></entry>""",
                    messages.get(0).text(ITEM));
            assertEquals("""
                    <?xml version="1.0" encoding="UTF-8" standalone="no"?><b:entry xmlns:b="urn:b" xmlns="urn:a"><id>2</id></b:entry>""",
                    messages.get(1).text(ITEM));
        }
    }

    // F25, X31: json-items in a POST fails the run: only a GET streams its body
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatJsonItemsInAPostFailsTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            byte[] body = utf8(ONE_ITEM);
            served.add(body);
            engineCase.source().script(request -> new Answer(200, JSON, body, Duration.ZERO));
            Ending ending = engineCase.run("""
                    specification bodies "a POST" {
                      topic "bodies"

                      post list "https://source.test/items" {
                        items json-items key jq '.id' {
                          store item
                        }
                      }
                    }
                    """);

            assertEquals(Status.FAILED, ending.status());
            assertEquals(List.of("NoSuchElementException: No value present"), ending.causes());
            assertEquals(List.of("POST /items"), engineCase.source().lines());
            assertEquals(List.of(), engineCase.positions(TOPIC));
        }
    }
}
