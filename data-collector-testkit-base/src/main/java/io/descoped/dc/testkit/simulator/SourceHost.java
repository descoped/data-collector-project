package io.descoped.dc.testkit.simulator;

import io.undertow.Undertow;
import io.undertow.connector.PooledByteBuffer;
import io.undertow.server.AbstractServerConnection;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.HeaderValues;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Pattern;

/**
 * A host of simulated sources on the loopback address: each source is served under its name,
 * {@code http://127.0.0.1:<port>/<name>/...}, each request on a virtual thread of its own, so a source may hold a
 * request as long as it likes. A text's origin is sent to a source by the setting
 * {@code data.collector.http.hostMapping}, whose pairs {@link #mapping(String, String)} gives. The host writes a
 * {@code Date} of the time it answers, which a source may replace with its own clock's, and tells a source when the
 * client gave up on a request ({@link SourceExchange#closedByTheClient()}).
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
public final class SourceHost implements AutoCloseable {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*");
    private static final String LOOPBACK = "127.0.0.1";

    private final Map<String, SimulatedSource> sources = new ConcurrentHashMap<>();
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final Undertow server;
    private final int port;

    private SourceHost() {
        server = Undertow.builder().addHttpListener(0, LOOPBACK).setHandler(this::handle).build();
        server.start();
        port = ((InetSocketAddress) server.getListenerInfo().getFirst().getAddress()).getPort();
    }

    /**
     * Starts a host on a free port of the loopback address, serving no source yet.
     *
     * @return the host
     */
    public static SourceHost start() {
        return new SourceHost();
    }

    /**
     * Serves a source under a name, in place of one of the same name.
     *
     * @param name   the name, its path: ASCII letters, digits, {@code _} and {@code -}
     * @param source the source
     * @return this host
     */
    public SourceHost serve(String name, SimulatedSource source) {
        if (!NAME.matcher(Objects.requireNonNull(name, "name")).matches()) {
            throw new IllegalArgumentException("Not a name of a simulated source: " + name);
        }
        sources.put(name, Objects.requireNonNull(source, "source"));
        return this;
    }

    /**
     * The base URL of a source, served or not: {@code http://127.0.0.1:<port>/<name>}.
     *
     * @param name the source's name
     * @return the URL
     */
    public String url(String name) {
        return "http://" + LOOPBACK + ":" + port + "/" + name;
    }

    /**
     * One pair of the setting {@code data.collector.http.hostMapping}, which sends an origin's requests to a source.
     *
     * @param origin the origin a text names, such as {@code https://api.example.com}
     * @param name   the source's name
     * @return the pair, {@code origin=URL}; several are joined with {@code ;}
     */
    public String mapping(String origin, String name) {
        return Objects.requireNonNull(origin, "origin") + "=" + url(name);
    }

    /**
     * Stops the host: a request in flight is cut off.
     */
    @Override
    public void close() {
        server.stop();
        threads.shutdownNow();
    }

    private void handle(HttpServerExchange exchange) throws IOException {
        if (exchange.isInIoThread()) {
            exchange.dispatch(threads, this::handle);
            return;
        }
        exchange.startBlocking();
        String uri = exchange.getRequestURI();
        int slash = uri.indexOf('/', 1);
        String name = slash < 0 ? uri.substring(Math.min(1, uri.length())) : uri.substring(1, slash);
        SimulatedSource source = sources.get(name);
        // Undertow's cached Date is one for the whole JVM, and stops for good when a server that filled it stops
        // within that second: the host writes its own
        exchange.getResponseHeaders().put(Headers.DATE,
                DateTimeFormatter.RFC_1123_DATE_TIME.format(ZonedDateTime.now(ZoneOffset.UTC)));
        if (source == null) {
            exchange.setStatusCode(404);
            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, "text/plain");
            exchange.getResponseSender().send("No simulated source in the request path");
            return;
        }
        byte[] body = exchange.getInputStream().readAllBytes();
        String query = exchange.getQueryString();
        String target = (slash < 0 ? "/" : uri.substring(slash)) + (query == null || query.isEmpty() ? "" : "?" + query);
        source.serve(new Exchange(exchange, target, body));
    }

    // a request of the host, as a simulated source reads it
    private record Exchange(HttpServerExchange exchange, String target, byte[] body) implements SourceExchange {

        @Override
        public String method() {
            return exchange.getRequestMethod().toString();
        }

        @Override
        public Map<String, List<String>> headers() {
            Map<String, List<String>> headers = new LinkedHashMap<>();
            for (HeaderValues values : exchange.getRequestHeaders()) {
                headers.put(values.getHeaderName().toString(), List.copyOf(values));
            }
            return headers;
        }

        // Undertow does not read a connection while a request on it runs, so this reads it once, without waiting: on
        // a connection the client closed, the read ends at once. The client sends nothing more on an HTTP/1.1
        // connection before it has its answer; a byte that came all the same is kept for the connection's next
        // request. A request on another protocol, or on a connection that holds bytes of a next request, is never
        // counted
        @Override
        public boolean closedByTheClient() {
            if (!(exchange.getConnection() instanceof AbstractServerConnection connection)
                    || connection.getExtraBytes() != null) {
                return false;
            }
            PooledByteBuffer pooled = connection.getByteBufferPool().allocate();
            try {
                int read = connection.getOriginalSourceConduit().read(pooled.getBuffer());
                if (read > 0) {
                    pooled.getBuffer().flip();
                    connection.setExtraBytes(pooled);
                    pooled = null;
                }
                return read < 0;
            } catch (IOException _) {
                return true;
            } finally {
                if (pooled != null) {
                    pooled.close();
                }
            }
        }

        @Override
        public void answer(int status, Map<String, String> headers, byte[] answer) {
            exchange.setStatusCode(status);
            headers.forEach((name, value) -> exchange.getResponseHeaders().put(HttpString.tryFromString(name), value));
            exchange.getResponseSender().send(ByteBuffer.wrap(answer));
        }
    }
}
