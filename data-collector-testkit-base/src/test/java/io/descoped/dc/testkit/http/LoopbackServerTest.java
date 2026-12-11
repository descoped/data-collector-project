package io.descoped.dc.testkit.http;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The kit's own HTTP/1.1 server reads a body by its length or in chunks, keeps a connection for the next request,
 * answers HTTP/1.1 to a client that asks for h2c, gives a HEAD no body (and the Content-Length it is given), tells when
 * the client closed the connection while its request is held, ends a connection with no answer or within a body, writes
 * a header of more values once for each, honours a handler's Connection: close, streams a chunked body, and refuses a
 * CR or an LF in a header.
 */
class LoopbackServerTest {

    private static final List<String> SEEN = new CopyOnWriteArrayList<>();

    private static LoopbackServer echo() {
        return LoopbackServer.start(exchange -> {
            SEEN.add(exchange.method() + " " + exchange.target());
            exchange.answer(200, Map.of("Content-Type", List.of("text/plain")), exchange.body());
        });
    }

    // what a raw connection reads back until the server closes it
    private static String exchange(LoopbackServer server, String request) throws IOException {
        URI url = URI.create(server.url());
        try (Socket socket = new Socket(url.getHost(), url.getPort())) {
            socket.setSoTimeout(10_000);
            OutputStream out = socket.getOutputStream();
            out.write(request.getBytes(StandardCharsets.ISO_8859_1));
            out.flush();
            InputStream in = socket.getInputStream();
            ByteArrayOutputStream read = new ByteArrayOutputStream();
            in.transferTo(read);
            return read.toString(StandardCharsets.ISO_8859_1);
        }
    }

    @Test
    void thatTheJdkClientIsAnsweredOverHttp11OnOneConnection() throws IOException, InterruptedException {
        try (LoopbackServer server = echo(); HttpClient client = HttpClient.newHttpClient()) {
            for (String body : List.of("one", "two")) {
                HttpResponse<String> answer = client.send(HttpRequest.newBuilder(URI.create(server.url() + "/a?x=" + body))
                        .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
                assertEquals(200, answer.statusCode());
                assertEquals(HttpClient.Version.HTTP_1_1, answer.version());
                assertEquals(body, answer.body());
                assertTrue(answer.headers().firstValue("Date").isPresent());
            }
            HttpResponse<String> asked = client.send(HttpRequest.newBuilder(URI.create(server.url() + "/a"))
                    .GET().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(HttpClient.Version.HTTP_1_1, asked.version());
        }
    }

    // an answer leaves at once: with its head and body written apart and Nagle's algorithm on, each answer waited for
    // the client's delayed ACK, 40 ms on Linux (2 s for these 50), which macOS does not show
    @Test
    void thatFiftyAnswersOnOneConnectionAreNotHeldForTheClientsAck() throws IOException, InterruptedException {
        try (LoopbackServer server = echo();
             HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create(server.url() + "/a"))
                    .POST(HttpRequest.BodyPublishers.ofString("x".repeat(100))).build();
            client.send(request, HttpResponse.BodyHandlers.ofString());
            long start = System.nanoTime();
            for (int i = 0; i < 50; i++) {
                assertEquals(200, client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode());
            }
            long millis = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
            assertTrue(millis < 1000, () -> "50 answers took " + millis + " ms");
        }
    }

    @Test
    void thatAChunkedBodyIsReadAndAConnectionServesTwoRequests() throws IOException {
        try (LoopbackServer server = echo()) {
            String answers = exchange(server, """
                    POST /chunked HTTP/1.1\r
                    Host: x\r
                    Transfer-Encoding: chunked\r
                    \r
                    3;ext=1\r
                    abc\r
                    2\r
                    de\r
                    0\r
                    Trailer: t\r
                    \r
                    HEAD /head HTTP/1.1\r
                    Host: x\r
                    Content-Length: 2\r
                    Connection: close\r
                    \r
                    zz""");

            assertTrue(answers.startsWith("HTTP/1.1 200 OK\r\n"), answers);
            assertTrue(answers.contains("Content-Length: 5\r\n\r\nabcde"), answers);
            int second = answers.indexOf("HTTP/1.1 200 OK", 1);
            assertTrue(second > 0, answers);
            assertTrue(answers.substring(second).contains("Content-Length: 2\r\n"), answers);
            assertTrue(answers.substring(second).endsWith("\r\n\r\n"), "a HEAD gets no body: " + answers);
            assertTrue(answers.substring(second).contains("Connection: close\r\n"), answers);
        }
    }

    @Test
    void thatANoticeOfTheClientClosingIsGivenToAHeldRequest() throws IOException, InterruptedException {
        CountDownLatch arrived = new CountDownLatch(1);
        CountDownLatch told = new CountDownLatch(1);
        AtomicBoolean openWhileConnected = new AtomicBoolean();
        try (LoopbackServer server = LoopbackServer.start(exchange -> {
            openWhileConnected.set(!exchange.closedByTheClient());
            arrived.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!exchange.closedByTheClient() && System.nanoTime() < deadline) {
                LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
            }
            if (exchange.closedByTheClient()) {
                told.countDown();
            }
        })) {
            URI url = URI.create(server.url());
            try (Socket socket = new Socket(url.getHost(), url.getPort())) {
                socket.getOutputStream().write("GET /held HTTP/1.1\r\nHost: x\r\n\r\n"
                        .getBytes(StandardCharsets.ISO_8859_1));
                assertTrue(arrived.await(10, TimeUnit.SECONDS));
            }
            assertTrue(told.await(10, TimeUnit.SECONDS), "the held request is told the client closed");
            assertTrue(openWhileConnected.get(), "a connected client has not closed");
        }
    }

    @Test
    void thatAnAbortEndsTheConnectionWithNoAnswer() throws IOException {
        try (LoopbackServer server = LoopbackServer.start(LoopbackServer.Exchange::abort)) {
            assertEquals("", exchange(server, "GET /none HTTP/1.1\r\nHost: x\r\n\r\n"));
        }
    }

    @Test
    void thatAHeaderOfMoreValuesIsWrittenOnceForEach() throws IOException, InterruptedException {
        try (LoopbackServer server = LoopbackServer.start(exchange -> exchange.answer(401,
                Map.of("Set-Cookie", List.of("a=1", "b=2"), "WWW-Authenticate", List.of("Bearer", "Basic"),
                        "Link", List.of("<a>; rel=next")), new byte[0]));
             HttpClient client = HttpClient.newHttpClient()) {
            HttpResponse<String> answer = client.send(HttpRequest.newBuilder(URI.create(server.url() + "/x")).build(),
                    HttpResponse.BodyHandlers.ofString());

            assertEquals(List.of("a=1", "b=2"), answer.headers().allValues("Set-Cookie"));
            assertEquals(List.of("Bearer", "Basic"), answer.headers().allValues("WWW-Authenticate"));
            assertEquals(List.of("<a>; rel=next"), answer.headers().allValues("Link"));
        }
    }

    @Test
    void thatAHandlersConnectionCloseEndsTheConnection() throws IOException {
        try (LoopbackServer server = LoopbackServer.start(exchange -> exchange.answer(200,
                Map.of("Connection", List.of("close")), "one".getBytes(StandardCharsets.UTF_8)))) {
            String answers = exchange(server, "GET /a HTTP/1.1\r\nHost: x\r\n\r\nGET /b HTTP/1.1\r\nHost: x\r\n\r\n");

            assertTrue(answers.contains("Connection: close\r\n"), answers);
            assertEquals(answers.indexOf("HTTP/1.1 200"), answers.lastIndexOf("HTTP/1.1 200"), answers);
        }
    }

    @Test
    void thatAStreamedAnswerIsChunkedAndOneWithALengthIsCutShortByAnAbort() throws IOException, InterruptedException {
        try (LoopbackServer server = LoopbackServer.start(exchange -> {
            if (exchange.target().equals("/chunked")) {
                try (OutputStream body = exchange.stream(200, Map.of("Content-Type", List.of("text/plain")))) {
                    body.write("ab".getBytes(StandardCharsets.UTF_8));
                    body.write("cd".getBytes(StandardCharsets.UTF_8));
                }
            } else {
                OutputStream body = exchange.stream(200, Map.of("Content-Length", List.of("10")));
                body.write("abcd".getBytes(StandardCharsets.UTF_8));
                exchange.abort();
            }
        }); HttpClient client = HttpClient.newHttpClient()) {
            String chunked = exchange(server, "GET /chunked HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");
            assertTrue(chunked.contains("Transfer-Encoding: chunked\r\n"), chunked);
            assertTrue(chunked.endsWith("\r\n\r\n2\r\nab\r\n2\r\ncd\r\n0\r\n\r\n"), chunked);
            assertEquals("abcd", client.send(HttpRequest.newBuilder(URI.create(server.url() + "/chunked")).build(),
                    HttpResponse.BodyHandlers.ofString()).body());

            String cut = exchange(server, "GET /cut HTTP/1.1\r\nHost: x\r\n\r\n");
            assertTrue(cut.contains("Content-Length: 10\r\n") && cut.endsWith("\r\n\r\nabcd"), cut);
            assertThrows(IOException.class, () -> client.send(HttpRequest.newBuilder(URI.create(server.url() + "/cut"))
                    .build(), HttpResponse.BodyHandlers.ofString()));
        }
    }

    @Test
    void thatAHeadKeepsTheContentLengthItIsGiven() throws IOException {
        try (LoopbackServer server = LoopbackServer.start(exchange -> exchange.answer(200,
                Map.of("Content-Length", List.of("42")), new byte[0]))) {
            String answer = exchange(server, "HEAD /a HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");

            assertTrue(answer.contains("Content-Length: 42\r\n") && answer.endsWith("\r\n\r\n"), answer);
        }
    }

    @Test
    void thatACrOrAnLfInAHeaderIsRefused() throws IOException {
        List<Class<?>> refused = new CopyOnWriteArrayList<>();
        try (LoopbackServer server = LoopbackServer.start(exchange -> {
            for (Map<String, List<String>> headers : List.of(Map.of("X-A", List.of("a\r\nX-Injected: y")),
                    Map.of("X-A\nX-Injected", List.of("y")), Map.of("X-A", List.of("a\nb")))) {
                try {
                    exchange.answer(200, headers, new byte[0]);
                } catch (IllegalArgumentException e) {
                    refused.add(e.getClass());
                }
            }
            exchange.answer(204, Map.of(), new byte[0]);
        })) {
            String answer = exchange(server, "GET /a HTTP/1.1\r\nHost: x\r\nConnection: close\r\n\r\n");

            assertEquals(3, refused.size());
            assertTrue(answer.startsWith("HTTP/1.1 204 ") && !answer.contains("X-Injected"), answer);
        }
    }

    @Test
    void thatARequestThatIsNotHttp11EndsItsConnection() throws IOException {
        try (LoopbackServer server = echo()) {
            assertEquals("", exchange(server, "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"));
            assertFalse(SEEN.contains("PRI *"));
        }
    }
}
