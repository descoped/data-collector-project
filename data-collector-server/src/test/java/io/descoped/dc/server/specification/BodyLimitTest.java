package io.descoped.dc.server.specification;

import io.descoped.config.DynamicConfiguration;
import io.descoped.dc.server.base.controller.DispatchController;
import io.descoped.dc.server.base.spi.Controller;
import io.undertow.Undertow;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.NavigableMap;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The largest body the server reads for a specification ({@value SpecificationBody#MAX_BODY_BYTES}): a body above it
 * is answered 413 without being read, with a message that shows nothing of it, whether its length is given or it is
 * sent in chunks; a body at the limit is read.
 */
class BodyLimitTest {

    static final int LIMIT = 1024;
    static final String SECRET = "a-secret-in-the-body";

    Undertow server;
    String base;

    @BeforeEach
    void start() {
        DynamicConfiguration configuration = DynamicConfiguration.builder()
                .values(Map.of(SpecificationBody.MAX_BODY_BYTES, String.valueOf(LIMIT)))
                .build();
        NavigableMap<String, Controller> controllers = new TreeMap<>(Map.of(
                "/specifications", new SpecificationController(configuration, null)));
        server = Undertow.builder()
                .addHttpListener(0, "localhost")
                .setHandler(new DispatchController(controllers))
                .build();
        server.start();
        base = "http://localhost:" + ((InetSocketAddress) server.getListenerInfo().getFirst().getAddress()).getPort();
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    // a body one byte above the limit, with its length given: 413, and nothing of the body in the answer
    @Test
    @Timeout(60)
    void thatABodyAboveTheLimitIsAnswered413() throws IOException, InterruptedException {
        HttpResponse<String> response = post(HttpRequest.BodyPublishers.ofString(body(LIMIT + 1)));

        assertEquals(413, response.statusCode(), response.body());
        assertEquals("{\"message\":\"The body is larger than the server accepts\"}",
                response.body());
        assertFalse(response.body().contains(SECRET));
    }

    // the same body sent in chunks, without a length: the server stops reading at the limit and answers 413
    @Test
    @Timeout(60)
    void thatAChunkedBodyAboveTheLimitIsAnswered413() throws IOException, InterruptedException {
        byte[] bytes = body(4 * LIMIT).getBytes(StandardCharsets.UTF_8);
        HttpResponse<String> response = post(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(bytes)));

        assertEquals(413, response.statusCode(), response.body());
        assertFalse(response.body().contains(SECRET));
    }

    // a client that reads the answer only once it has sent its whole body, larger than what the socket's buffers hold and
    // than Undertow's own limit of 2 MiB: the rest of the body is discarded, so the connection is not reset under it
    @Test
    @Timeout(60)
    void thatAClientThatSendsItsWholeBodyFirstReadsThe413() throws IOException {
        byte[] piece = new byte[64 * 1024];
        int pieces = 128;
        URI address = URI.create(base);
        try (Socket socket = new Socket(address.getHost(), address.getPort())) {
            OutputStream out = socket.getOutputStream();
            out.write(("POST /specifications/validate HTTP/1.1\r\nHost: localhost\r\nContent-Length: "
                    + (long) pieces * piece.length + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            for (int i = 0; i < pieces; i++) {
                out.write(piece);
            }
            out.flush();
            BufferedReader answer = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                    StandardCharsets.US_ASCII));
            assertEquals("HTTP/1.1 413 Request Entity Too Large", answer.readLine());
        }
    }

    // a body of exactly the limit is read and validated: a text that does not read gives its diagnostics, 200
    @Test
    @Timeout(60)
    void thatABodyAtTheLimitIsRead() throws IOException, InterruptedException {
        HttpResponse<String> response = post(HttpRequest.BodyPublishers.ofString(body(LIMIT)));

        assertEquals(200, response.statusCode(), response.body());
    }

    // the setting: a whole number from 1; anything else stops the server, with a message that names the setting only
    @Test
    void thatTheSettingIsAWholeNumberFromOne() {
        assertEquals(SpecificationBody.DEFAULT_MAX_BODY_BYTES,
                SpecificationBody.maxBodyBytes(DynamicConfiguration.builder().values(Map.of()).build()));
        assertEquals(2048, SpecificationBody.maxBodyBytes(configured("2048")));
        for (String wrong : new String[]{"0", "-1", "ten", "4294967296", " 2048"}) {
            DynamicConfiguration configuration = configured(wrong);
            IllegalStateException e = assertThrows(IllegalStateException.class,
                    () -> SpecificationBody.maxBodyBytes(configuration));
            assertEquals("data.collector.server.max-body-bytes is not a whole number from 1 to 2147483647", e.getMessage());
        }
    }

    static DynamicConfiguration configured(String value) {
        return DynamicConfiguration.builder().values(Map.of(SpecificationBody.MAX_BODY_BYTES, value)).build();
    }

    // a text of exactly this many bytes (ASCII), starting with the secret
    static String body(int bytes) {
        return SECRET + "x".repeat(bytes - SECRET.length());
    }

    HttpResponse<String> post(HttpRequest.BodyPublisher body) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build()) {
            return client.send(HttpRequest.newBuilder(URI.create(base + "/specifications/validate")).POST(body).build(),
                    HttpResponse.BodyHandlers.ofString());
        }
    }
}
