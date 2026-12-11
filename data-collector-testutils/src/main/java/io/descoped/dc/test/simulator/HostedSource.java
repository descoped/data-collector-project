package io.descoped.dc.test.simulator;

import io.descoped.dc.testkit.simulator.SourceExchange;
import io.undertow.connector.PooledByteBuffer;
import io.undertow.server.AbstractServerConnection;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.HeaderValues;
import io.undertow.util.HttpString;
import org.xnio.IoUtils;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A simulated source of the test kit ({@link io.descoped.dc.testkit.simulator.SimulatedSource}, such as the scripted
 * source), served by the test server: each request is given to it as a {@link SourceExchange}.
 *
 * @param source the source of the kit
 */
record HostedSource(io.descoped.dc.testkit.simulator.SimulatedSource source) implements SimulatedSource {

    HostedSource {
        Objects.requireNonNull(source, "source");
    }

    @Override
    public void handle(HttpServerExchange exchange, String path) throws IOException {
        byte[] body = exchange.getInputStream().readAllBytes();
        String query = exchange.getQueryString();
        String target = path + (query == null || query.isEmpty() ? "" : "?" + query);
        source.serve(new Exchange(exchange, target, body));
    }

    // a request of the test server, as a source of the kit reads it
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

        /**
         * Whether the client has closed the connection: Undertow does not read a connection while a request on it
         * runs, so this reads it once, without waiting, and on a connection the client closed the read ends at once.
         * The client sends nothing more on an HTTP/1.1 connection before it has its answer; a byte that came all the
         * same is kept for the connection's next request. A request on another protocol, or on a connection that holds
         * bytes of a next request, is never counted.
         */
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
        public void answer(int status, Map<String, List<String>> headers, byte[] answer) {
            head(status, headers);
            exchange.getResponseSender().send(ByteBuffer.wrap(answer));
        }

        // Undertow writes the body as it is with a Content-Length, and chunks it without one
        @Override
        public OutputStream stream(int status, Map<String, List<String>> headers) {
            head(status, headers);
            return exchange.getOutputStream();
        }

        @Override
        public void abort() {
            IoUtils.safeClose(exchange.getConnection());
        }

        private void head(int status, Map<String, List<String>> headers) {
            headers.forEach((name, values) -> values.forEach(value -> {
                if (value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0 || name.indexOf('\r') >= 0
                        || name.indexOf('\n') >= 0) {
                    throw new IllegalArgumentException("The header " + name + " holds a CR or an LF");
                }
            }));
            exchange.setStatusCode(status);
            headers.forEach((name, values) -> exchange.getResponseHeaders().putAll(HttpString.tryFromString(name),
                    values));
        }
    }
}
