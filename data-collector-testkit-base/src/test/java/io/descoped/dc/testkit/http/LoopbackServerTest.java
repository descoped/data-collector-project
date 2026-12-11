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
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The kit's own HTTP/1.1 server reads a body by its length or in chunks, keeps a connection for the next request,
 * answers HTTP/1.1 to a client that asks for h2c, gives a HEAD no body, and tells when the client closed the connection
 * while its request is held.
 */
class LoopbackServerTest {

    private static final List<String> SEEN = new CopyOnWriteArrayList<>();

    private static LoopbackServer echo() {
        return LoopbackServer.start(exchange -> {
            SEEN.add(exchange.method() + " " + exchange.target());
            exchange.answer(200, Map.of("Content-Type", "text/plain"), exchange.body());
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

    @Test
    void thatAChunkedBodyIsReadAndAConnectionServesTwoRequests() throws IOException {
        try (LoopbackServer server = echo()) {
            String answers = exchange(server, "POST /chunked HTTP/1.1\r\nHost: x\r\nTransfer-Encoding: chunked\r\n\r\n"
                    + "3;ext=1\r\nabc\r\n2\r\nde\r\n0\r\nTrailer: t\r\n\r\n"
                    + "HEAD /head HTTP/1.1\r\nHost: x\r\nContent-Length: 2\r\nConnection: close\r\n\r\nzz");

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
    void thatARequestThatIsNotHttp11EndsItsConnection() throws IOException {
        try (LoopbackServer server = echo()) {
            assertEquals("", exchange(server, "PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n"));
            assertFalse(SEEN.contains("PRI *"));
        }
    }
}
