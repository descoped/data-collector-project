package io.descoped.dc.core;

import io.descoped.dc.core.executor.WorkerStatus;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Pins of what a source receives from the engine, byte for byte where a caller can see it (inventory group F):
 * the request line, the headers as the test server sees them, and the body. The scripted source records each request
 * as Undertow gives it: a header's name in the case Undertow keeps for it, and the headers in no order the wire had
 * (Undertow's header map does not keep it), so the headers are compared as a sorted map. The headers the JDK's HTTP
 * client adds on its own (Connection, HTTP2-Settings, Host, Upgrade, Content-Length), and dc's User-Agent, are part of
 * what a source receives, so they are pinned too.
 *
 * Signed bodies are pinned in SigningPinsTest; what the source's statuses do in RequestStatusPinsTest.
 */
@ExtendWith(TestServerExtension.class)
class RequestPinsTest {

    static final String TOPIC = "requests";
    static final String EMPTY = "{}";
    static final String DASHES = "--";
    static final String CONNECTION = "Connection";
    static final String CONTENT_LENGTH = "Content-Length";
    static final String CONTENT_TYPE = "Content-Type";
    static final String HOST = "Host";
    static final String UPGRADE = "Upgrade";
    static final String USER_AGENT = "User-Agent";
    static final String HTTP2_SETTINGS = "HTTP2-Settings";
    static final String ITEMS = """
            {"items": [{"id": "1"}]}""";

    @Inject
    TestServer testServer;

    // the headers of a request, sorted by name as the test server sees it; dc's User-Agent and the h2c settings are
    // given as what they start with and that they are there, since dc and the JDK write their versions there
    static Map<String, List<String>> headers(Received request) {
        Map<String, List<String>> headers = new TreeMap<>(request.headers());
        headers.computeIfPresent(USER_AGENT, (name, values) -> values.stream()
                .map(value -> value.startsWith("data-collector/") ? "data-collector/<version>" : value).toList());
        headers.computeIfPresent(HTTP2_SETTINGS, (name, values) -> values.stream()
                .map(value -> value.isEmpty() ? value : "<settings>").toList());
        return headers;
    }

    // the headers every request has: dc's User-Agent, its Accept-Encoding and, when nothing reads the answer and no line
    // sets another, its Accept */*; and what the JDK's client adds: it asks to upgrade to HTTP/2 over plain HTTP (h2c) on every request,
    // and the test server never takes it up, so every request stays HTTP/1.1
    Map<String, List<String>> clientHeaders() {
        Map<String, List<String>> headers = new TreeMap<>();
        headers.put("Accept", List.of("*/*"));
        headers.put("Accept-Encoding", List.of("gzip, deflate"));
        headers.put(CONNECTION, List.of("Upgrade, HTTP2-Settings"));
        headers.put(HTTP2_SETTINGS, List.of("<settings>"));
        headers.put(HOST, List.of(URI.create(testServer.testURL("/")).getAuthority()));
        headers.put(UPGRADE, List.of("h2c"));
        headers.put(USER_AGENT, List.of("data-collector/<version>"));
        return headers;
    }

    Map<String, List<String>> clientHeadersWith(Map<String, List<String>> more) {
        Map<String, List<String>> headers = clientHeaders();
        headers.putAll(more);
        return headers;
    }

    // F1, F3, F4, F18 (h2c), inventory question 8: a GET sends no body and no Content-Length. The specification's
    // header, filled, goes with every request; the request's own header with its request only. The Host is the test
    // server's, where the host mapping sent the request, not the origin of the text. Every request asks to upgrade
    // to h2c, and the server never does, so the client asks again on each
    @Test
    @Timeout(60)
    void thatAGetSendsTheHeadersOfTheSpecificationAndTheRequestAndThoseTheClientAdds() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json("/items".equals(request.path()) ? ITEMS : EMPTY));
            Ending ending = engineCase.run("""
                    specification requests "a GET" {
                      uses api 1, jq 1
                      topic "requests"
                      source "https://source.test" {
                        header x-spec = "spec ${a}"
                      }
                      parameter a = "A"

                      get list "https://source.test/items?q=${a}" {
                        header x-pin = "pin"
                        header Accept = "application/json"
                        items jq '.items[]' key jq '.id' {
                          call doc(id = jq '.id')
                          store item
                        }
                      }

                      get doc(id) "https://source.test/doc/${id}" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            List<Received> requests = engineCase.source().requests();
            assertEquals(List.of("GET /items?q=A", "GET /doc/1"), engineCase.source().lines());
            assertEquals(clientHeadersWith(Map.of("Accept", List.of("application/json"), "x-pin", List.of("pin"),
                    "x-spec", List.of("spec A"))), headers(requests.get(0)));
            assertEquals(clientHeadersWith(Map.of("x-spec", List.of("spec A"))), headers(requests.get(1)));
            assertEquals(0, requests.get(0).body().length);
            assertEquals(0, requests.get(1).body().length);
        }
    }

    // F5: a text body is the filled template in UTF-8 (the platform's charset), with its Content-Length and no
    // Content-Type
    @Test
    @Timeout(60)
    void thatAPostSendsItsTextBodyFilledInUtf8WithoutAContentType() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(EMPTY));
            Ending ending = engineCase.run("""
                    specification requests "a POST" {
                      uses api 1
                      topic "requests"
                      parameter a = "a b&c=d"

                      post send "https://source.test/send" {
                        body text "hello ${a} æ\\n"
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received request = engineCase.source().requests().getFirst();
            assertEquals("POST /send", request.line());
            byte[] body = "hello a b&c=d æ\n".getBytes(StandardCharsets.UTF_8);
            assertArrayEquals(body, request.body());
            assertEquals(clientHeadersWith(Map.of(CONTENT_LENGTH, List.of(String.valueOf(body.length)))), headers(request));
        }
    }

    // F4: a POST without a body sends an empty one, with Content-Length 0
    @Test
    @Timeout(60)
    void thatAPostWithoutABodySendsAnEmptyOne() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(EMPTY));
            Ending ending = engineCase.run("""
                    specification requests "a POST" {
                      uses api 1
                      topic "requests"

                      post send "https://source.test/send" {
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received request = engineCase.source().requests().getFirst();
            assertEquals("POST /send", request.line());
            assertEquals(0, request.body().length);
            assertEquals(clientHeadersWith(Map.of(CONTENT_LENGTH, List.of("0"))), headers(request));
        }
    }

    // X7, X33: a multipart body, byte for byte. A value and a file name are filled in, as every value is (before,
    // they were sent as written), the charset a part names is not used (its text is sent in UTF-8), and a file part
    // has no Content-Type. The boundary is a random UUID, given in the Content-Type
    @Test
    @Tag("odd")
    @Timeout(60)
    void thatAMultipartBodyFillsItsPartsAndDropsTheirCharset() throws Exception {
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            engineCase.source().script(request -> Answer.json(EMPTY));
            Ending ending = engineCase.run("""
                    specification requests "a multipart POST" {
                      uses api 1
                      topic "requests"
                      parameter a = "A"

                      post send "https://source.test/send" {
                        part name = "v ${a} æ" charset "ISO-8859-1"
                        part doc file "f ${a}.txt" = "content ${a}"
                      }
                    }
                    """);

            assertEquals(WorkerStatus.COMPLETED, ending.status(), ending.causes()::toString);
            Received request = engineCase.source().requests().getFirst();
            String contentType = request.header(CONTENT_TYPE);
            assertTrue(contentType.matches("multipart/form-data;boundary=[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"), contentType);
            String boundary = contentType.substring(contentType.indexOf('=') + 1);
            byte[] body = (DASHES + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"name\"\r\n\r\n"
                    + "v A æ\r\n"
                    + DASHES + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"doc\"; filename=\"f A.txt\"\r\n\r\n"
                    + "content A\r\n"
                    + DASHES + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);
            assertEquals(new String(body, StandardCharsets.UTF_8), request.bodyText());
            assertArrayEquals(body, request.body(), "the text of the part is UTF-8, not ISO-8859-1");
            assertEquals(clientHeadersWith(Map.of(CONTENT_LENGTH, List.of(String.valueOf(body.length)),
                    CONTENT_TYPE, List.of(contentType))), headers(request));
        }
    }
}
