package io.descoped.dc.testkit.simulator;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
 * A source a test scripts for one case, served by a {@link SourceHost} or another host of simulated sources under the
 * name {@value #NAME}. The test gives a script, a function
 * from the request to its answer (a status, a content type, a body and a delay), so the source can answer pages of
 * entries, a status on a chosen request (by how many times the same request came before) or a slow answer. A test can
 * hold a request line back ({@link #hold(String, String)}) until it lets it go, so the test decides what happens while
 * that request is in flight.
 * <p>
 * The source keeps a record of every request it got, in order: the method, the path and query, the headers, the body,
 * when it came, and how many requests were in flight at that moment, itself included. A request is in flight from
 * when it comes until its answer is sent, a held or delayed one too. It also keeps the requests the client gave up on
 * before the source answered them ({@link #abandoned()}), where its host can tell.
 * <p>
 * A case of the test kit makes its own source ({@code SpecificationCase.open()}); a source that a host shares among
 * tests is safe while test classes run one at a time, each calling {@link #reset()} before it scripts the source.
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only
 * adds to it.
 */
public final class ScriptedSource implements SimulatedSource {

    /**
     * The source's name, the path its host serves it under.
     */
    public static final String NAME = "scripted";

    private static final Logger LOG = LoggerFactory.getLogger(ScriptedSource.class);
    // a held request that is never released is answered after this long, so a failed test does not hang the server
    private static final int HOLD_SECONDS = 30;
    private static final Function<Received, Answer> NOTHING_SCRIPTED = request -> Answer.text(404, "No response "
            + "scripted");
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

    /**
     * Creates a source with nothing scripted: it answers every request {@code 404}.
     */
    public ScriptedSource() {
        // reset gives the state a test starts from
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
     * delayed, as the host tells ({@link SourceExchange#closedByTheClient()}).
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
    public void serve(SourceExchange exchange) throws IOException {
        Received request = received(exchange.method(), exchange.target(), exchange.headers(), exchange.body());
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
            boolean closed = exchange.closedByTheClient();
            synchronized (lock) {
                inFlight--;
                if (closed) {
                    abandoned.add(request);
                }
            }
        }
        write(exchange, answer, answerHeaders.get().apply(request));
    }

    // writes an answer as it says it is given: whole, not at all, cut short or chunked; the headers of the source go
    // after the content type, the answer's own after them
    static void write(SourceExchange exchange, Answer answer, Map<String, String> sourceHeaders) throws IOException {
        Delivery delivery = answer.delivery();
        if (delivery.kind() == Delivery.Kind.NONE) {
            exchange.abort();
            return;
        }
        Map<String, List<String>> headers = new LinkedHashMap<>();
        if (answer.contentType() != null) {
            headers.put("Content-Type", List.of(answer.contentType()));
        }
        sourceHeaders.forEach((name, value) -> {
            headers.keySet().removeIf(name::equalsIgnoreCase);
            headers.put(name, List.of(value));
        });
        answer.headers().forEach((name, values) -> {
            String known = headers.keySet().stream().filter(name::equalsIgnoreCase).findFirst().orElse(name);
            headers.computeIfAbsent(known, _ -> new ArrayList<>());
            List<String> all = new ArrayList<>(headers.get(known));
            all.addAll(values);
            headers.put(known, all);
        });
        switch (delivery.kind()) {
            case WHOLE -> exchange.answer(answer.status(), headers, answer.body());
            case CUT_SHORT -> {
                headers.put("Content-Length", List.of(String.valueOf(answer.body().length)));
                OutputStream body = exchange.stream(answer.status(), headers);
                body.write(answer.body(), 0, Math.min(delivery.bytes(), answer.body().length));
                body.flush();
                exchange.abort();
            }
            case CHUNKED -> {
                OutputStream body = exchange.stream(answer.status(), headers);
                byte[] whole = answer.body();
                try {
                    for (int from = 0; from < whole.length; from += delivery.bytes()) {
                        if (from > 0 && !delivery.pause().isZero()) {
                            TimeUnit.NANOSECONDS.sleep(delivery.pause().toNanos());
                        }
                        body.write(whole, from, Math.min(delivery.bytes(), whole.length - from));
                    }
                    body.close();
                } catch (InterruptedException _) {
                    Thread.currentThread().interrupt();
                    exchange.abort();
                }
            }
            case NONE -> throw new IllegalStateException("answered above");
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
            return Objects.requireNonNull(script.get().apply(request), "the script returned no response");
        } catch (RuntimeException e) {
            LOG.error("The script of the scripted source failed on {}", request.line(), e);
            return Answer.text(500, "The script failed");
        }
    }

    // the parameters of a query, decoded, each with its values in order
    private static Map<String, List<String>> query(String query) {
        Map<String, List<String>> parameters = new LinkedHashMap<>();
        for (String pair : query.split("&")) {
            int equals = pair.indexOf('=');
            String name = URLDecoder.decode(equals < 0 ? pair : pair.substring(0, equals), StandardCharsets.UTF_8);
            String value = equals < 0 ? "" : URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8);
            if (!name.isEmpty()) {
                parameters.computeIfAbsent(name, n -> new ArrayList<>()).add(value);
            }
        }
        return parameters;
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
            if (question < 0) {
                return null;
            }
            List<String> values = ScriptedSource.query(target.substring(question + 1)).get(name);
            return values == null || values.isEmpty() ? null : values.getFirst();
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
     * @param headers     more headers, each name with its values, after the content type and the source's
     *                    {@link #answerHeaders} headers
     * @param delivery    how the answer is given: whole, not at all ({@link #noAnswer()}), chunked
     *                    ({@link #chunked}) or cut short ({@link #cutShortAfter})
     */
    public record Answer(int status, String contentType, byte[] body, Duration delay, Map<String, List<String>> headers,
                         Delivery delivery) {

        /**
         * Copies the headers, and checks that no name or value holds a CR or an LF.
         *
         * @param status      the status code
         * @param contentType the content type, or {@code null} for none
         * @param body        the body
         * @param delay       how long the source waits before it answers
         * @param headers     more headers, each name with its values
         * @param delivery    how the answer is given
         */
        public Answer {
            Map<String, List<String>> copy = new LinkedHashMap<>();
            headers.forEach((name, values) -> {
                if (name.indexOf('\r') >= 0 || name.indexOf('\n') >= 0
                        || values.stream().anyMatch(value -> value.indexOf('\r') >= 0 || value.indexOf('\n') >= 0)) {
                    throw new IllegalArgumentException("The header " + name + " contains a CR or an LF");
                }
                copy.put(name, List.copyOf(values));
            });
            headers = Collections.unmodifiableMap(copy);
            Objects.requireNonNull(delivery, "delivery");
        }

        /**
         * An answer given whole, with no more headers.
         *
         * @param status      the status code
         * @param contentType the content type, or {@code null} for none
         * @param body        the body
         * @param delay       how long the source waits before it answers
         */
        public Answer(int status, String contentType, byte[] body, Duration delay) {
            this(status, contentType, body, delay, Map.of(), Delivery.WHOLE);
        }

        /**
         * No answer: the connection ends when the request has come, as a server's that fails does, for a client's
         * retry, or a refresh of a token that fails on no answer.
         *
         * @return the answer
         */
        public static Answer noAnswer() {
            return new Answer(0, null, new byte[0], Duration.ZERO, Map.of(), new Delivery(Delivery.Kind.NONE, 0,
                    Duration.ZERO));
        }

        /**
         * The same answer with one more value of a header; a name given twice is sent twice, as two
         * {@code Set-Cookie}, {@code WWW-Authenticate} or {@code Link}.
         *
         * @param name  the header's name
         * @param value its value
         * @return the answer
         */
        public Answer header(String name, String value) {
            Map<String, List<String>> more = new LinkedHashMap<>(headers);
            List<String> values = new ArrayList<>(more.getOrDefault(name, List.of()));
            values.add(Objects.requireNonNull(value, "value"));
            more.put(Objects.requireNonNull(name, "name"), values);
            return new Answer(status, contentType, body, delay, more, delivery);
        }

        /**
         * The same answer with its body chunked, in pieces with a pause between: a body that trickles, for a client's
         * timeout of a read.
         *
         * @param bytes the bytes of a piece, at least 1
         * @param pause the pause before each piece after the first
         * @return the answer
         */
        public Answer chunked(int bytes, Duration pause) {
            if (bytes < 1) {
                throw new IllegalArgumentException("A piece has at least one byte");
            }
            return new Answer(status, contentType, body, delay, headers,
                    new Delivery(Delivery.Kind.CHUNKED, bytes, Objects.requireNonNull(pause, "pause")));
        }

        /**
         * The same answer with the {@code Content-Length} of its whole body, of which the connection ends after a
         * number of bytes: a failure in the middle of a body.
         *
         * @param bytes the bytes sent before the connection ends
         * @return the answer
         */
        public Answer cutShortAfter(int bytes) {
            if (bytes < 0 || bytes >= body.length) {
                throw new IllegalArgumentException("A body is cut short within it: 0 to " + (body.length - 1));
            }
            return new Answer(status, contentType, body, delay, headers,
                    new Delivery(Delivery.Kind.CUT_SHORT, bytes, Duration.ZERO));
        }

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
            return new Answer(status, "application/json", json.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }

        /**
         * An XML document, with status 200.
         *
         * @param xml the document
         * @return the answer
         */
        public static Answer xml(String xml) {
            return new Answer(200, "application/xml", xml.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }

        /**
         * Plain text.
         *
         * @param status the status code
         * @param text   the text
         * @return the answer
         */
        public static Answer text(int status, String text) {
            return new Answer(status, "text/plain", text.getBytes(StandardCharsets.UTF_8), Duration.ZERO);
        }

        /**
         * The same answer, given after a delay.
         *
         * @param delay how long the source waits before it answers
         * @return the answer
         */
        public Answer after(Duration delay) {
            return new Answer(status, contentType, body, delay, headers, delivery);
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Answer(int otherStatus, var otherContentType, var otherBody, var otherDelay,
                                           var otherHeaders, var otherDelivery)
                    && status == otherStatus && Objects.equals(contentType, otherContentType)
                    && Arrays.equals(body, otherBody) && delay.equals(otherDelay) && headers.equals(otherHeaders)
                    && delivery.equals(otherDelivery);
        }

        @Override
        public int hashCode() {
            return Objects.hash(status, contentType, Arrays.hashCode(body), delay, headers, delivery);
        }

        @Override
        public String toString() {
            return "Answer{status=" + status + ", contentType=" + contentType + ", body=" + body.length
                    + " bytes, delay=" + delay + ", headers=" + headers.keySet() + ", delivery=" + delivery + "}";
        }
    }

    /**
     * How an answer is given: whole, not at all, chunked in pieces, or cut short.
     *
     * @param kind  the kind
     * @param bytes the bytes of a piece (chunked), or sent before the connection ends (cut short); 0 otherwise
     * @param pause the pause before each piece after the first (chunked); zero otherwise
     */
    public record Delivery(Kind kind, int bytes, Duration pause) {

        /**
         * Whole, at once.
         */
        public static final Delivery WHOLE = new Delivery(Kind.WHOLE, 0, Duration.ZERO);

        /**
         * Checks the kind and the pause are given.
         *
         * @param kind  the kind
         * @param bytes the bytes
         * @param pause the pause
         */
        public Delivery {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(pause, "pause");
        }

        /**
         * The kinds of delivery.
         */
        public enum Kind {
            /** The answer at once. */
            WHOLE,
            /** No answer: the connection ends. */
            NONE,
            /** The body chunked, in pieces. */
            CHUNKED,
            /** The body cut short: the connection ends within it. */
            CUT_SHORT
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
