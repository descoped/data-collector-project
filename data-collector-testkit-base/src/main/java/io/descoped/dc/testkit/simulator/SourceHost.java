package io.descoped.dc.testkit.simulator;

import io.descoped.dc.testkit.http.LoopbackServer;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * A host of simulated sources on the loopback address: each source is served under its name,
 * {@code http://127.0.0.1:<port>/<name>/...}, each connection on a virtual thread of its own, so a source may hold a
 * request as long as it likes. It speaks HTTP/1.1 with the kit's own server, which needs no library: a plug-in's tests
 * get no HTTP server on their path. A text's origin is sent to a source by the setting
 * {@code data.collector.http.host-mapping}, whose pairs {@link #mapping(String, String)} gives. The host writes a
 * {@code Date} of the time it answers, which a source may replace with its own clock's, and tells a source when the
 * client gave up on a request ({@link SourceExchange#closedByTheClient()}).
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
public final class SourceHost implements AutoCloseable {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9_-]*");

    private final Map<String, SimulatedSource> sources = new ConcurrentHashMap<>();
    private final LoopbackServer server;

    private SourceHost() {
        server = LoopbackServer.start(this::handle);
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
        return server.url() + "/" + name;
    }

    /**
     * One pair of the setting {@code data.collector.http.host-mapping}, which sends an origin's requests to a source.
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
        server.close();
    }

    private void handle(LoopbackServer.Exchange exchange) throws IOException {
        String whole = exchange.target();
        int question = whole.indexOf('?');
        String path = question < 0 ? whole : whole.substring(0, question);
        int slash = path.indexOf('/', 1);
        String name = slash < 0 ? path.substring(Math.min(1, path.length())) : path.substring(1, slash);
        SimulatedSource source = sources.get(name);
        if (source == null) {
            exchange.answer(404, Map.of("Content-Type", List.of("text/plain")),
                    "No simulated source in the request path".getBytes(StandardCharsets.UTF_8));
            return;
        }
        String target = (slash < 0 ? "/" : path.substring(slash)) + (question < 0 ? "" : whole.substring(question));
        source.serve(new Exchange(exchange, target));
    }

    // a request of the host, as a simulated source reads it
    private record Exchange(LoopbackServer.Exchange exchange, String target) implements SourceExchange {

        @Override
        public String method() {
            return exchange.method();
        }

        @Override
        public Map<String, List<String>> headers() {
            return exchange.headers();
        }

        @Override
        public byte[] body() {
            return exchange.body();
        }

        @Override
        public boolean closedByTheClient() {
            return exchange.closedByTheClient();
        }

        @Override
        public void answer(int status, Map<String, List<String>> headers, byte[] answer) throws IOException {
            exchange.answer(status, headers, answer);
        }

        @Override
        public OutputStream stream(int status, Map<String, List<String>> headers) throws IOException {
            return exchange.stream(status, headers);
        }

        @Override
        public void abort() {
            exchange.abort();
        }
    }
}
