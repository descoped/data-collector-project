package io.descoped.dc.fetcher.browser;

import io.undertow.Undertow;
import io.undertow.server.handlers.BlockingHandler;
import io.undertow.util.HttpString;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A site of the tests on this machine: each path answers as a test sets it, and every request it got is kept.
 */
final class Site implements AutoCloseable {

    /**
     * An answer of the site.
     *
     * @param status  the status
     * @param headers the headers
     * @param body    the body
     */
    record Answer(int status, Map<String, String> headers, byte[] body) {

        static Answer html(String html) {
            return new Answer(200, Map.of("Content-Type", "text/html; charset=utf-8"),
                    html.getBytes(StandardCharsets.UTF_8));
        }

        static Answer of(String type, byte[] body) {
            return new Answer(200, Map.of("Content-Type", type), body);
        }

        static Answer redirect(int status, String location) {
            return new Answer(status, Map.of("Location", location), new byte[0]);
        }
    }

    /**
     * A request the site got.
     *
     * @param path    its path
     * @param headers its headers, by their names in lower case
     * @param query   its query, or empty
     * @param body    its body, as text
     */
    record Received(String path, Map<String, String> headers, String query, String body) {
    }

    private final Undertow server;
    private final String host;
    private final int port;
    private final Map<String, Answer> answers = new ConcurrentHashMap<>();
    private final List<Received> received = Collections.synchronizedList(new ArrayList<>());

    private Site(String bind, String host) {
        this.host = host;
        server = Undertow.builder().addHttpListener(0, bind).setHandler(new BlockingHandler(exchange -> {
            String body = new String(exchange.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            Map<String, String> headers = new LinkedHashMap<>();
            exchange.getRequestHeaders().forEach(header -> headers.put(
                    header.getHeaderName().toString().toLowerCase(Locale.ROOT), header.getFirst()));
            received.add(new Received(exchange.getRequestPath(), headers, exchange.getQueryString(), body));
            Answer answer = answers.getOrDefault(exchange.getRequestPath(), new Answer(404, Map.of(), new byte[0]));
            exchange.setStatusCode(answer.status());
            answer.headers().forEach((name, value) -> exchange.getResponseHeaders().put(new HttpString(name), value));
            exchange.getResponseSender().send(ByteBuffer.wrap(answer.body()));
        })).build();
        server.start();
        port = ((InetSocketAddress) server.getListenerInfo().getFirst().getAddress()).getPort();
    }

    /**
     * A site on the loopback address.
     *
     * @return the site
     */
    static Site start() {
        return new Site("127.0.0.1", "127.0.0.1");
    }

    /**
     * A site bound to an address, reached by a host name.
     *
     * @param bind the address it listens on
     * @param host the host its URLs name
     * @return the site
     */
    static Site start(String bind, String host) {
        return new Site(bind, host);
    }

    Site answer(String path, Answer answer) {
        answers.put(path, answer);
        return this;
    }

    URI url(String path) {
        return URI.create("http://" + host + ":" + port + path);
    }

    String origin() {
        return "http://" + host + ":" + port;
    }

    List<Received> received() {
        synchronized (received) {
            return List.copyOf(received);
        }
    }

    List<String> paths() {
        return received().stream().map(Received::path).toList();
    }

    @Override
    public void close() {
        server.stop();
    }
}
