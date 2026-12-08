package io.descoped.dc.test.simulator;

import io.undertow.connector.PooledByteBuffer;
import io.undertow.server.AbstractServerConnection;
import io.undertow.server.HttpServerExchange;
import io.undertow.util.HeaderValues;
import io.undertow.util.Headers;
import io.undertow.util.HttpString;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * A source a test scripts for one case, served under {@code /simulated/scripted/}. The test gives a script, a function
 * from the request to its answer (a status, a content type, a body and a delay), so the source can answer pages of
 * entries, a status on a chosen request (by how many times the same request came before) or a slow answer. A test can
 * hold a request line back ({@link #hold(String, String)}) until it lets it go, so the test decides what happens while
 * that request is in flight.
 * <p>
 * The source keeps a record of every request it got, in order: the method, the path and query, the headers, the body,
 * when it came, and how many requests were in flight at that moment, itself included. A request is in flight from
 * when it comes until its answer is sent, a held or delayed one too. It also keeps the requests the client gave up on
 * before the source answered them ({@link #abandoned()}).
 * <p>
 * The state is shared by every test in the JVM, which is safe while test classes run one at a time: a test calls
 * {@link #reset()} before it scripts the source.
 * <p>
 * Stable, as a part of the test kit (docs/sdk.md, "The test kit"): from the first SDK release a minor version only
 * adds to it.
 */
public final class ScriptedSource implements SimulatedSource {

    /**
     * The source's name, its path under {@code /simulated}.
     */
    public static final String NAME = "scripted";

    private static final Logger LOG = LoggerFactory.getLogger(ScriptedSource.class);
    // a held request that is never released is answered after this long, so a failed test does not hang the server
    private static final int HOLD_SECONDS = 30;
    private static final Function<Received, Answer> NOTHING_SCRIPTED = request -> Answer.text(404, "No answer scripted");
    private static final Function<Received, Map<String, String>> NO_HEADERS = request -> Map.of();

    private final Object lock = new Object();
    private final List<Received> requests = new ArrayList<>();
    private final List<Received> abandoned = new ArrayList<>();
    private final Map<String, Integer> repeats = new HashMap<>();
    private final List<Hold> holds = new CopyOnWriteArrayList<>();
    private final AtomicReference<Function<Received, Answer>> script = new AtomicReference<>(NOTHING_SCRIPTED);
    private final AtomicReference<Function<Received, Map<String, String>>> answerHeaders = new AtomicReference<>(NO_HEADERS);
    private int inFlight;
    private int maxInFlight;

    ScriptedSource() {
    }

    /**
     * Forgets the script, the requests and the holds; a held request is answered.
     */
    public void reset() {
        holds.forEach(Hold::release);
        holds.clear();
        script.set(NOTHING_SCRIPTED);
        answerHeaders.set(NO_HEADERS);
        synchronized (lock) {
            requests.clear();
            abandoned.clear();
            repeats.clear();
            maxInFlight = inFlight;
        }
    }

    /**
     * Sets the script: the answer to each request. A request the script throws on gets 500.
     *
     * @param script the answer to a request
     */
    public void script(Function<Received, Answer> script) {
        this.script.set(Objects.requireNonNull(script));
    }

    /**
     * Holds back every request of one line, until the hold is released, the source is reset, or for at most 30
     * seconds. The request is in the record while it is held.
     *
     * @param method the request's method
     * @param target the request's path and query, as sent
     * @return the hold
     */
    public Hold hold(String method, String target) {
        Hold hold = new Hold(line(method, target));
        holds.add(hold);
        return hold;
    }

    /**
     * Releases every hold.
     */
    public void releaseAll() {
        holds.forEach(Hold::release);
    }

    /**
     * The requests since the last {@link #reset()}, in the order they came.
     *
     * @return the requests
     */
    public List<Received> requests() {
        synchronized (lock) {
            return List.copyOf(requests);
        }
    }

    /**
     * The requests since the last {@link #reset()}, in the order they were answered, that the client had given up on
     * when the source was about to answer them: the client closed the connection while the request was held or
     * delayed. Undertow does not read a connection while a request on it runs, so the source reads it once, without
     * waiting, just before it answers: on a connection the client closed, the read ends at once. The client sends
     * nothing more on an HTTP/1.1 connection before it has its answer; a byte that came all the same is kept for the
     * connection's next request. A request on another protocol, or on a connection that holds bytes of a next
     * request, is never counted.
     *
     * @return the requests
     */
    public List<Received> abandoned() {
        synchronized (lock) {
            return List.copyOf(abandoned);
        }
    }

    /**
     * The requests since the last {@link #reset()}, in the order they came, each as its method and target.
     *
     * @return the request lines
     */
    public List<String> lines() {
        return requests().stream().map(Received::line).toList();
    }

    /**
     * The most requests that were in flight at once since the last {@link #reset()}.
     *
     * @return the number
     */
    public int maxInFlight() {
        synchronized (lock) {
            return maxInFlight;
        }
    }

    /**
     * Holds back every request whose line (its method and target, such as {@code GET /doc/7}) the test picks, until
     * the hold is released, the source is reset, or for at most 30 seconds, as {@link #hold(String, String)} holds
     * one line.
     *
     * @param lines which request lines to hold
     * @return the hold
     */
    public Hold hold(Predicate<String> lines) {
        Hold hold = new Hold(Objects.requireNonNull(lines));
        holds.add(hold);
        return hold;
    }

    /**
     * How many requests are in flight now: come, and not yet answered.
     *
     * @return the number
     */
    public int inFlight() {
        synchronized (lock) {
            return inFlight;
        }
    }

    /**
     * Sets the headers of each answer, besides its content type, until the next {@link #reset()}. Each name is sent
     * with its one value.
     *
     * @param headers the headers of the answer to a request
     */
    public void answerHeaders(Function<Received, Map<String, String>> headers) {
        this.answerHeaders.set(Objects.requireNonNull(headers));
    }

    @Override
    public void handle(HttpServerExchange exchange, String path) throws IOException {
        byte[] body = exchange.getInputStream().readAllBytes();
        String query = exchange.getQueryString();
        String target = path + (query == null || query.isEmpty() ? "" : "?" + query);
        Received request = received(exchange.getRequestMethod().toString(), target, headers(exchange), body);
        Answer answer;
        try {
            for (Hold hold : holds) {
                hold.await(request.line());
            }
            answer = answer(request);
            if (!answer.delay().isZero()) {
                TimeUnit.NANOSECONDS.sleep(answer.delay().toNanos());
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            answer = Answer.text(503, "Interrupted");
        } finally {
            boolean closed = closedByTheClient(exchange);
            synchronized (lock) {
                inFlight--;
                if (closed) {
                    abandoned.add(request);
                }
            }
        }
        exchange.setStatusCode(answer.status());
        if (answer.contentType() != null) {
            exchange.getResponseHeaders().put(Headers.CONTENT_TYPE, answer.contentType());
        }
        answerHeaders.get().apply(request).forEach((name, value) -> exchange.getResponseHeaders().put(HttpString.tryFromString(name), value));
        exchange.getResponseSender().send(ByteBuffer.wrap(answer.body()));
    }

    // whether the client has closed the connection: a read that does not wait ends at once on a closed connection
    private static boolean closedByTheClient(HttpServerExchange exchange) {
        if (!(exchange.getConnection() instanceof AbstractServerConnection connection) || connection.getExtraBytes() != null) {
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

    private Received received(String method, String target, Map<String, List<String>> headers, byte[] body) {
        synchronized (lock) {
            inFlight++;
            maxInFlight = Math.max(maxInFlight, inFlight);
            String line = line(method, target);
            int repeat = repeats.merge(line, 1, Integer::sum) - 1;
            Received request = new Received(method, target, headers, body, Instant.now(), repeat, inFlight);
            requests.add(request);
            return request;
        }
    }

    private Answer answer(Received request) {
        try {
            return Objects.requireNonNull(script.get().apply(request), "the script gave no answer");
        } catch (RuntimeException e) {
            LOG.error("The script of the scripted source failed on {}", request.line(), e);
            return Answer.text(500, "The script failed");
        }
    }

    private static Map<String, List<String>> headers(HttpServerExchange exchange) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (HeaderValues values : exchange.getRequestHeaders()) {
            headers.put(values.getHeaderName().toString(), List.copyOf(values));
        }
        return headers;
    }

    static String line(String method, String target) {
        return method.toUpperCase(Locale.ROOT) + " " + target;
    }

    /**
     * A request the source got.
     *
     * @param method   the method
     * @param target   the path and query, as sent
     * @param headers  the headers, each name as sent with its values in order
     * @param body     the body, empty when there is none
     * @param at       when it came
     * @param repeat   how many requests of the same line came before it
     * @param inFlight how many requests were in flight when it came, itself included
     */
    public record Received(String method, String target, Map<String, List<String>> headers, byte[] body, Instant at,
                           int repeat, int inFlight) {

        /**
         * The request as its method and target, such as {@code GET /items?page=0}.
         *
         * @return the line
         */
        public String line() {
            return ScriptedSource.line(method, target);
        }

        /**
         * The path, without the query.
         *
         * @return the path
         */
        public String path() {
            int question = target.indexOf('?');
            return question < 0 ? target : target.substring(0, question);
        }

        /**
         * The first value of a query parameter, decoded.
         *
         * @param name the parameter's name
         * @return the value, or {@code null} when the query does not have it
         */
        public String query(String name) {
            int question = target.indexOf('?');
            return question < 0 ? null : Documents.first(Documents.query(target.substring(question + 1)), name);
        }

        /**
         * The first value of a header, whatever the case of its name.
         *
         * @param name the header's name
         * @return the value, or {@code null} when the request does not have it
         */
        public String header(String name) {
            return headers.entrySet().stream()
                    .filter(header -> header.getKey().equalsIgnoreCase(name) && !header.getValue().isEmpty())
                    .map(header -> header.getValue().getFirst())
                    .findFirst()
                    .orElse(null);
        }

        /**
         * The body as UTF-8 text.
         *
         * @return the text
         */
        public String bodyText() {
            return new String(body, StandardCharsets.UTF_8);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Received(var otherMethod, var otherTarget, var otherHeaders, var otherBody,
                    var otherAt, int otherRepeat, int otherInFlight)
                    && method.equals(otherMethod) && target.equals(otherTarget) && headers.equals(otherHeaders)
                    && Arrays.equals(body, otherBody) && at.equals(otherAt) && repeat == otherRepeat
                    && inFlight == otherInFlight;
        }

        @Override
        public int hashCode() {
            return Objects.hash(method, target, headers, Arrays.hashCode(body), at, repeat, inFlight);
        }

        @Override
        public String toString() {
            return line() + " (repeat " + repeat + ", in flight " + inFlight + ", body " + body.length + " bytes)";
        }
    }

    /**
     * An answer of the source.
     *
     * @param status      the status code
     * @param contentType the content type, or {@code null} for none
     * @param body        the body
     * @param delay       how long the source waits before it answers
     */
    public record Answer(int status, String contentType, byte[] body, Duration delay) {

        /**
         * A JSON document, with status 200.
         *
         * @param json the document
         * @return the answer
         */
        public static Answer json(String json) {
            return json(200, json);
        }

        /**
         * A JSON document.
         *
         * @param status the status code
         * @param json   the document
         * @return the answer
         */
        public static Answer json(int status, String json) {
            return new Answer(status, Documents.JSON, json.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }

        /**
         * An XML document, with status 200.
         *
         * @param xml the document
         * @return the answer
         */
        public static Answer xml(String xml) {
            return new Answer(200, Documents.XML, xml.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }

        /**
         * Plain text.
         *
         * @param status the status code
         * @param text   the text
         * @return the answer
         */
        public static Answer text(int status, String text) {
            return new Answer(status, Documents.TEXT, text.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }

        /**
         * The same answer, given after a delay.
         *
         * @param delay how long the source waits before it answers
         * @return the answer
         */
        public Answer after(Duration delay) {
            return new Answer(status, contentType, body, delay);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Answer(int otherStatus, var otherContentType, var otherBody, var otherDelay)
                    && status == otherStatus && Objects.equals(contentType, otherContentType)
                    && Arrays.equals(body, otherBody) && delay.equals(otherDelay);
        }

        @Override
        public int hashCode() {
            return Objects.hash(status, contentType, Arrays.hashCode(body), delay);
        }

        @Override
        public String toString() {
            return "Answer{status=" + status + ", contentType=" + contentType + ", body=" + body.length + " bytes, delay=" + delay + "}";
        }
    }

    /**
     * A request line held back: each request of it waits until the hold is released.
     */
    public static final class Hold {

        private final Predicate<String> lines;
        private final CountDownLatch arrived = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        Hold(String line) {
            this(line::equals);
        }

        Hold(Predicate<String> lines) {
            this.lines = lines;
        }

        /**
         * Waits until a request of the held line has come.
         *
         * @param timeout how long to wait
         * @param unit    the unit of the timeout
         * @return whether a request has come
         * @throws InterruptedException when the waiting thread is interrupted
         */
        public boolean awaitArrived(long timeout, TimeUnit unit) throws InterruptedException {
            return arrived.await(timeout, unit);
        }

        /**
         * Lets the held requests be answered, and those that come later.
         */
        public void release() {
            released.countDown();
        }

        void await(String requestLine) throws InterruptedException {
            if (lines.test(requestLine)) {
                arrived.countDown();
                if (!released.await(HOLD_SECONDS, TimeUnit.SECONDS)) {
                    LOG.error("A held request of the scripted source was not released in {} s: {}", HOLD_SECONDS, requestLine);
                }
            }
        }
    }
}
