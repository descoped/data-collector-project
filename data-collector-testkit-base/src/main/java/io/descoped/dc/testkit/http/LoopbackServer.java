package io.descoped.dc.testkit.http;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;

/**
 * The kit's own HTTP/1.1 server on the loopback address, so that a plug-in's tests need no HTTP server of a library: a
 * {@link ServerSocket}, and a virtual thread for each connection, which reads its requests one after the other (the
 * request line, the headers, a body by {@code Content-Length} or chunked) and keeps the connection for the next one
 * unless either side says {@code Connection: close}. It speaks plain HTTP, or HTTPS with a client certificate required
 * in the handshake ({@link #startTls}), whose certificate a handler reads ({@link Exchange#peerCertificate()}). An
 * upgrade a client asks for ({@code Upgrade: h2c}, as the JDK's client asks on {@code http}) is ignored: the answer is
 * HTTP/1.1. A request is handled on its connection's thread, so a
 * handler may hold it as long as it likes; closing the server cuts off every connection and interrupts its thread.
 * <p>
 * Not exported: the host of simulated sources and the site of the fetchers' contract are built on it.
 */
public final class LoopbackServer implements AutoCloseable {

    /**
     * What a server does with each request.
     */
    @FunctionalInterface
    public interface Handler {

        /**
         * Handles a request: answers it, or ends its connection without an answer.
         *
         * @param exchange the request
         * @throws IOException when the answer cannot be written
         */
        void handle(Exchange exchange) throws IOException;
    }

    // the longest request line or header line, and the most header lines, a request may have
    private static final int MAX_LINE = 16 * 1024;
    private static final int MAX_HEADERS = 200;
    private static final byte[] CRLF = {'\r', '\n'};
    // how long a look at a connection waits for a byte when the client may have closed it
    private static final int LOOK_MILLIS = 1;
    // an answer's head and the start of its body, written at once
    private static final int BUFFER_BYTES = 64 * 1024;

    private final ServerSocket socket;
    private final String scheme;
    private final Handler handler;
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final Set<Socket> connections = ConcurrentHashMap.newKeySet();
    private volatile boolean closed;

    private LoopbackServer(Handler handler, SSLContext tls) throws IOException {
        this.handler = Objects.requireNonNull(handler, "handler");
        if (tls == null) {
            socket = new ServerSocket();
            scheme = "http";
        } else {
            SSLServerSocket secure = (SSLServerSocket) tls.getServerSocketFactory().createServerSocket();
            secure.setNeedClientAuth(true);
            socket = secure;
            scheme = "https";
        }
        socket.bind(new InetSocketAddress(InetAddress.ofLiteral("127.0.0.1"), 0), 64);
        threads.execute(this::accept);
    }

    /**
     * Starts a server on a free port of the loopback address.
     *
     * @param handler what it does with each request
     * @return the server
     */
    public static LoopbackServer start(Handler handler) {
        try {
            return new LoopbackServer(handler, null);
        } catch (IOException e) {
            throw new UncheckedIOException("A server on the loopback address does not start", e);
        }
    }

    /**
     * Starts a server of HTTPS on a free port of the loopback address, which requires a client certificate in the
     * handshake: the context's trust managers decide which, and a client without one the context trusts fails the
     * handshake before any request is read.
     *
     * @param context its key, the certificate it gives, and the certificates it trusts
     * @param handler what it does with each request
     * @return the server
     */
    public static LoopbackServer startTls(SSLContext context, Handler handler) {
        try {
            return new LoopbackServer(handler, Objects.requireNonNull(context, "context"));
        } catch (IOException e) {
            throw new UncheckedIOException("A server of HTTPS on the loopback address does not start", e);
        }
    }

    /**
     * The server's base URL, {@code http://127.0.0.1:<port>}, or {@code https://} for a server of HTTPS.
     *
     * @return the URL, without a slash at its end
     */
    public String url() {
        return scheme + "://" + socket.getInetAddress().getHostAddress() + ":" + socket.getLocalPort();
    }

    /**
     * Stops the server: no connection is accepted, every open one is cut off and its thread interrupted.
     */
    @Override
    public void close() {
        closed = true;
        try {
            socket.close();
        } catch (IOException _) {
            // closed all the same
        }
        for (Socket connection : connections) {
            closeQuietly(connection);
        }
        threads.shutdownNow();
    }

    private void accept() {
        while (!closed) {
            Socket connection;
            try {
                connection = socket.accept();
            } catch (IOException _) {
                // the server is closed
                return;
            }
            connections.add(connection);
            try {
                threads.execute(() -> serve(connection));
            } catch (RuntimeException _) {
                // the server is closing
                connections.remove(connection);
                closeQuietly(connection);
            }
        }
    }

    private void serve(Socket connection) {
        try (connection) {
            // no wait for the client's ACK: a head and a body written apart, with Nagle's algorithm on, wait for the
            // client's delayed ACK of the head (40 ms on Linux) before the body leaves; and an answer of up to
            // BUFFER_BYTES leaves at its flush in one write
            connection.setTcpNoDelay(true);
            Input in = new Input(connection);
            OutputStream out = new BufferedOutputStream(connection.getOutputStream(), BUFFER_BYTES);
            boolean open = true;
            while (open && !closed) {
                Exchange exchange = Exchange.read(in, out);
                if (exchange == null) {
                    return;
                }
                try {
                    handler.handle(exchange);
                } catch (IOException | RuntimeException _) {
                    if (!exchange.answered && !exchange.aborted) {
                        exchange.answer(500, Map.of(), new byte[0]);
                    } else if (exchange.streaming != null) {
                        // a failure in the middle of a body: the connection ends, as a server's that fails then
                        exchange.abort();
                    }
                }
                if (!exchange.aborted && !exchange.answered) {
                    exchange.answer(200, Map.of(), new byte[0]);
                }
                if (!exchange.aborted && exchange.streaming != null) {
                    exchange.streaming.close();
                }
                if (exchange.aborted) {
                    return;
                }
                open = exchange.keepAlive;
            }
        } catch (IOException | RuntimeException _) {
            // the client went away, the request is not HTTP/1.1, or the server is closing: the connection ends
        } finally {
            connections.remove(connection);
        }
    }

    // a character of a token (RFC 9110, 5.6.2), which a header's name is
    private static boolean tokenChar(int c) {
        return c > 32 && c < 127 && "\"(),/:;<=>?@[\\]{}".indexOf(c) < 0;
    }

    private static void closeQuietly(Socket connection) {
        try {
            connection.close();
        } catch (IOException _) {
            // closed all the same
        }
    }

    /**
     * One request, as a handler reads it, and its one answer.
     */
    public static final class Exchange {

        private final String method;
        private final String target;
        private final Map<String, List<String>> headers;
        private final byte[] body;
        private final Input in;
        private final OutputStream out;
        private boolean keepAlive;
        private boolean answered;
        private boolean aborted;
        // the body being written, by stream
        private Body streaming;

        private Exchange(String method, String target, Map<String, List<String>> headers, byte[] body, Input in,
                         OutputStream out, boolean keepAlive) {
            this.method = method;
            this.target = target;
            this.headers = headers;
            this.body = body;
            this.in = in;
            this.out = out;
            this.keepAlive = keepAlive;
        }

        // the next request of a connection, or null when the client closed it before one
        private static Exchange read(Input in, OutputStream out) throws IOException {
            String line = in.line();
            while (line != null && line.isEmpty()) {
                // a blank line before a request is let pass (RFC 9112, 2.2)
                line = in.line();
            }
            if (line == null) {
                return null;
            }
            String[] parts = line.split(" ", -1);
            if (parts.length != 3 || !parts[2].startsWith("HTTP/1.")) {
                throw new IOException("Not a request line of HTTP/1.1");
            }
            Map<String, List<String>> headers = headers(in);
            String target = originForm(parts[1]);
            if (has(headers, "Expect", "100-continue")) {
                out.write("HTTP/1.1 100 Continue\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                out.flush();
            }
            byte[] body;
            if (has(headers, "Transfer-Encoding", "chunked")) {
                body = chunked(in);
            } else {
                String length = first(headers, "Content-Length");
                body = length == null ? new byte[0] : in.bytes(contentLength(length));
            }
            boolean keepAlive = "HTTP/1.1".equals(parts[2])
                    ? !has(headers, "Connection", "close") : has(headers, "Connection", "keep-alive");
            return new Exchange(parts[0], target, headers, body, in, out, keepAlive);
        }

        private static Map<String, List<String>> headers(Input in) throws IOException {
            Map<String, List<String>> headers = new LinkedHashMap<>();
            Map<String, String> names = new LinkedHashMap<>();
            for (int count = 0; ; count++) {
                String line = in.line();
                if (line == null) {
                    throw new IOException("The connection ended in the headers");
                }
                if (line.isEmpty()) {
                    return headers;
                }
                int colon = line.indexOf(':');
                if (count >= MAX_HEADERS || colon <= 0 || line.charAt(0) == ' ' || line.charAt(0) == '\t') {
                    throw new IOException("Not a header line of HTTP/1.1");
                }
                String name = line.substring(0, colon);
                String key = names.computeIfAbsent(name.toLowerCase(Locale.ROOT), _ -> name);
                headers.computeIfAbsent(key, _ -> new ArrayList<>()).add(line.substring(colon + 1).strip());
            }
        }

        // a request target in absolute form is read as the path and query it names
        private static String originForm(String target) {
            if (target.startsWith("/")) {
                return target;
            }
            int scheme = target.indexOf("://");
            if (scheme < 0) {
                return target;
            }
            int path = target.indexOf('/', scheme + 3);
            return path < 0 ? "/" : target.substring(path);
        }

        private static byte[] chunked(Input in) throws IOException {
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            while (true) {
                String size = in.line();
                if (size == null) {
                    throw new IOException("The connection ended in a chunked body");
                }
                int extension = size.indexOf(';');
                int length;
                try {
                    length = Integer.parseInt((extension < 0 ? size : size.substring(0, extension)).strip(), 16);
                } catch (NumberFormatException e) {
                    throw new IOException("Not the size of a chunk", e);
                }
                if (length < 0) {
                    throw new IOException("Not the size of a chunk");
                }
                if (length == 0) {
                    // the trailer, which is read and left out
                    headers(in);
                    return body.toByteArray();
                }
                body.write(in.bytes(length));
                if (!"".equals(in.line())) {
                    throw new IOException("A chunk does not end with CRLF");
                }
            }
        }

        private static int contentLength(String value) throws IOException {
            try {
                int length = Integer.parseInt(value.strip());
                if (length < 0) {
                    throw new IOException("Not a Content-Length");
                }
                return length;
            } catch (NumberFormatException e) {
                throw new IOException("Not a Content-Length", e);
            }
        }

        private static String first(Map<String, List<String>> headers, String name) {
            for (Map.Entry<String, List<String>> header : headers.entrySet()) {
                if (header.getKey().equalsIgnoreCase(name)) {
                    return header.getValue().getFirst();
                }
            }
            return null;
        }

        // whether a header lists a token among its comma separated values
        private static boolean has(Map<String, List<String>> headers, String name, String token) {
            for (Map.Entry<String, List<String>> header : headers.entrySet()) {
                if (!header.getKey().equalsIgnoreCase(name)) {
                    continue;
                }
                for (String value : header.getValue()) {
                    for (String each : value.split(",")) {
                        if (each.strip().equalsIgnoreCase(token)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /**
         * The request's method, such as {@code GET}.
         *
         * @return the method
         */
        public String method() {
            return method;
        }

        /**
         * The request's path and query, as sent: {@code /source/items?page=1}.
         *
         * @return the target
         */
        public String target() {
            return target;
        }

        /**
         * The request's headers, each name as the client sent it first, with its values in order.
         *
         * @return the headers
         */
        public Map<String, List<String>> headers() {
            Map<String, List<String>> copy = new LinkedHashMap<>();
            headers.forEach((name, values) -> copy.put(name, List.copyOf(values)));
            return copy;
        }

        /**
         * The request's body, read whole.
         *
         * @return the body, empty when there is none
         */
        public byte[] body() {
            return body.clone();
        }

        /**
         * Whether the client has closed the connection: a look at the connection that reads its end. The client sends
         * nothing more on an HTTP/1.1 connection before it has its answer; a byte that came all the same is kept for
         * the connection's next request.
         *
         * @return {@code true} when the client closed it
         */
        public boolean closedByTheClient() {
            return in.ended();
        }

        /**
         * The certificate the client gave in the handshake of HTTPS, the first of its chain.
         *
         * @return the certificate, or {@code null} on plain HTTP or when the client gave none
         */
        public X509Certificate peerCertificate() {
            if (!(in.connection instanceof SSLSocket secure)) {
                return null;
            }
            try {
                Certificate[] chain = secure.getSession().getPeerCertificates();
                return chain.length > 0 && chain[0] instanceof X509Certificate first ? first : null;
            } catch (SSLPeerUnverifiedException _) {
                return null;
            }
        }

        /**
         * Writes the answer, once: the status, the headers (a name with more values is written once for each), a
         * {@code Date} unless they give one, a {@code Content-Length}, and the body. A {@code HEAD} request and a status
         * without content are given no body; a {@code HEAD} keeps the {@code Content-Length} the headers give. A
         * {@code Connection: close} among the headers ends the connection after the answer.
         *
         * @param status  the status code
         * @param given   the headers, each name with its values
         * @param content the body, empty for none
         * @throws IOException              when the answer cannot be written
         * @throws IllegalArgumentException when a header's name or value holds a CR or an LF, or a name is not a token
         */
        public void answer(int status, Map<String, List<String>> given, byte[] content) throws IOException {
            String length = String.valueOf(content.length);
            if ("HEAD".equals(method)) {
                String declared = first(given, "Content-Length");
                length = declared == null ? length : declared;
            }
            head(status, given, length);
            if (!bodiless(status) && !"HEAD".equals(method)) {
                out.write(content);
            }
            out.flush();
        }

        /**
         * Starts an answer whose body the caller writes: with the {@code Content-Length} the headers give, the bytes
         * as they are written, and a body that ends short of it ends the connection; without one, in chunks of
         * {@code Transfer-Encoding: chunked}, each write sent at once. Closing the stream ends the answer; {@link
         * #abort()} ends the connection in the middle of the body.
         *
         * @param status the status code
         * @param given  the headers, each name with its values
         * @return the body
         * @throws IOException              when the head cannot be written
         * @throws IllegalArgumentException when a header's name or value holds a CR or an LF, or a name is not a token
         */
        public OutputStream stream(int status, Map<String, List<String>> given) throws IOException {
            String declared = first(given, "Content-Length");
            long length;
            try {
                length = declared == null ? -1 : Long.parseLong(declared.strip());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Not a Content-Length: " + declared, e);
            }
            boolean none = bodiless(status) || "HEAD".equals(method);
            head(status, given, declared == null ? null : String.valueOf(length));
            out.flush();
            streaming = new Body(none ? 0 : length, none);
            return streaming;
        }

        /**
         * Ends the connection without an answer, or in the middle of one, as a server that fails does.
         */
        public void abort() {
            aborted = true;
            in.close();
        }

        private static boolean bodiless(int status) {
            return status < 200 || status == 204 || status == 304;
        }

        // writes the head; a length of null is a chunked body
        private void head(int status, Map<String, List<String>> given, String length) throws IOException {
            if (answered || aborted) {
                throw new IllegalStateException("The request already has a response");
            }
            check(given);
            answered = true;
            boolean bodiless = bodiless(status);
            StringBuilder head = new StringBuilder("HTTP/1.1 ").append(status).append(' ').append(reason(status))
                    .append("\r\n");
            boolean date = false;
            for (Map.Entry<String, List<String>> header : given.entrySet()) {
                String name = header.getKey();
                if (name.equalsIgnoreCase("Content-Length") || name.equalsIgnoreCase("Transfer-Encoding")) {
                    continue;
                }
                if (name.equalsIgnoreCase("Connection")) {
                    keepAlive &= !has(Map.of(name, header.getValue()), "Connection", "close");
                    continue;
                }
                date |= name.equalsIgnoreCase("Date");
                for (String value : header.getValue()) {
                    head.append(name).append(": ").append(value).append("\r\n");
                }
            }
            if (!date) {
                head.append("Date: ").append(DateTimeFormatter.RFC_1123_DATE_TIME.format(
                        ZonedDateTime.now(ZoneOffset.UTC))).append("\r\n");
            }
            if (!bodiless) {
                head.append(length == null ? "Transfer-Encoding: chunked" : "Content-Length: " + length)
                        .append("\r\n");
            }
            if (!keepAlive) {
                head.append("Connection: close\r\n");
            }
            head.append("\r\n");
            out.write(head.toString().getBytes(StandardCharsets.ISO_8859_1));
        }

        // a header's name is a token and no name or value holds a CR or an LF, which would split the answer
        private static void check(Map<String, List<String>> given) {
            for (Map.Entry<String, List<String>> header : given.entrySet()) {
                String name = header.getKey();
                if (name == null || name.isEmpty() || !name.chars().allMatch(LoopbackServer::tokenChar)) {
                    throw new IllegalArgumentException("Not the name of a header: " + name);
                }
                for (String value : header.getValue()) {
                    if (value == null || value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0) {
                        throw new IllegalArgumentException("The header " + name + " has a value with a CR or an LF");
                    }
                }
            }
        }

        // the body of a streamed answer: counted to its length, or in chunks
        private final class Body extends OutputStream {

            private final long length;
            private final boolean none;
            private long written;
            private boolean closed;

            Body(long length, boolean none) {
                this.length = length;
                this.none = none;
            }

            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] bytes, int offset, int count) throws IOException {
                Objects.checkFromIndexSize(offset, count, bytes.length);
                if (closed || aborted) {
                    throw new IOException("The response has ended");
                }
                if (none || count == 0) {
                    return;
                }
                if (length >= 0) {
                    if (written + count > length) {
                        throw new IOException("More than the Content-Length " + length);
                    }
                    out.write(bytes, offset, count);
                } else {
                    out.write((Integer.toHexString(count) + "\r\n").getBytes(StandardCharsets.US_ASCII));
                    out.write(bytes, offset, count);
                    out.write(CRLF);
                }
                written += count;
                out.flush();
            }

            @Override
            public void close() throws IOException {
                if (closed || aborted) {
                    return;
                }
                closed = true;
                if (none) {
                    out.flush();
                } else if (length < 0) {
                    out.write("0\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                } else if (written < length) {
                    // a body short of its length: the client sees the connection end in the middle of it
                    abort();
                }
            }
        }

        private static String reason(int status) {
            return switch (status) {
                case 200 -> "OK";
                case 201 -> "Created";
                case 204 -> "No Content";
                case 206 -> "Partial Content";
                case 301 -> "Moved Permanently";
                case 302 -> "Found";
                case 303 -> "See Other";
                case 304 -> "Not Modified";
                case 307 -> "Temporary Redirect";
                case 308 -> "Permanent Redirect";
                case 400 -> "Bad Request";
                case 401 -> "Unauthorized";
                case 403 -> "Forbidden";
                case 404 -> "Not Found";
                case 405 -> "Method Not Allowed";
                case 410 -> "Gone";
                case 429 -> "Too Many Requests";
                case 500 -> "Internal Server Error";
                case 501 -> "Not Implemented";
                case 502 -> "Bad Gateway";
                case 503 -> "Service Unavailable";
                case 504 -> "Gateway Timeout";
                default -> "Status";
            };
        }
    }

    // the bytes of a connection, buffered, read one line or one count at a time
    private static final class Input {

        private final Socket connection;
        private final InputStream in;
        private final byte[] buffer = new byte[8192];
        private int position;
        private int limit;
        private boolean end;

        Input(Socket connection) throws IOException {
            this.connection = connection;
            this.in = connection.getInputStream();
        }

        // reads more into the buffer, once every byte read is taken; false at the end of the connection
        private boolean fill() throws IOException {
            if (end) {
                return false;
            }
            // called only when every byte read is taken
            int read = in.read(buffer, 0, buffer.length);
            if (read < 0) {
                end = true;
                return false;
            }
            position = 0;
            limit = read;
            return true;
        }

        // a line without its CRLF (or a bare LF), or null when the connection ends before one starts
        String line() throws IOException {
            ByteArrayOutputStream line = new ByteArrayOutputStream();
            while (true) {
                if (position == limit && !fill()) {
                    if (line.size() == 0) {
                        return null;
                    }
                    throw new IOException("The connection ended in a line");
                }
                byte next = buffer[position++];
                if (next == '\n') {
                    byte[] bytes = line.toByteArray();
                    int length = bytes.length > 0 && bytes[bytes.length - 1] == '\r' ? bytes.length - 1 : bytes.length;
                    return new String(bytes, 0, length, StandardCharsets.ISO_8859_1);
                }
                line.write(next);
                if (line.size() > MAX_LINE) {
                    throw new IOException("A line of the request is too long");
                }
            }
        }

        byte[] bytes(int count) throws IOException {
            byte[] bytes = new byte[count];
            int done = 0;
            while (done < count) {
                if (position == limit && !fill()) {
                    throw new IOException("The connection ended in a body");
                }
                int take = Math.min(count - done, limit - position);
                System.arraycopy(buffer, position, bytes, done, take);
                position += take;
                done += take;
            }
            return bytes;
        }

        // whether the client closed the connection: a byte already read, or one that comes within a moment, is kept;
        // a read that sees the end, or fails, says it is closed
        synchronized boolean ended() {
            if (position < limit) {
                return false;
            }
            if (end) {
                return true;
            }
            if (connection instanceof SSLSocket) {
                // a read that times out in the middle of a record of TLS is not one to try: the look is not made
                return false;
            }
            try {
                int timeout = connection.getSoTimeout();
                connection.setSoTimeout(LOOK_MILLIS);
                try {
                    return !fill();
                } catch (SocketTimeoutException _) {
                    return false;
                } finally {
                    connection.setSoTimeout(timeout);
                }
            } catch (IOException _) {
                return true;
            }
        }

        void close() {
            closeQuietly(connection);
        }
    }
}
