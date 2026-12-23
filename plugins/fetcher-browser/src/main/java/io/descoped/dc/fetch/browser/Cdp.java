package io.descoped.dc.fetch.browser;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.fetch.BodyTooLargeException;
import io.descoped.dc.api.fetch.FetchFailedException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.net.http.WebSocketHandshakeException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * One connection to a browser over the Chrome DevTools Protocol, with the JDK's WebSocket: commands sent with an id and
 * answered by it, and the events the browser sends, in order, for the one thread that renders the page. A message of
 * the browser longer than the most the connection takes (twice the most of a body, and a megabyte for the rest of the
 * message) ends the connection, and what waits on it fails with a {@link BodyTooLargeException}. Ending it
 * ({@link #end(long)}) closes the WebSocket with its handshake: it returns once the browser answered the close, or the
 * connection ended, or a while after. Closing it aborts the WebSocket at once: the browser drops the page and its
 * requests. Nothing of a message is ever in a failure's message: a page's text may hold anything. A connection of a
 * browser session keeps only the events it is told to
 * ({@link #connect(HttpClient, URI, long, long, Predicate, Consumer)}): {@code Fetch.requestPaused} of the one pattern
 * of a login's redirect, and what else the browser sends unasked is dropped as it comes.
 */
final class Cdp implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final int FORBIDDEN = 403;
    private static final String METHOD = "method";
    // what an event that wakes the thread when the connection ends holds
    private static final JsonNode ENDED = JSON.createObjectNode().put(METHOD, "dc.ended");

    private final Map<Long, CompletableFuture<JsonNode>> waiting = new ConcurrentHashMap<>();
    // unbounded: adding to it never fails
    private final BlockingQueue<JsonNode> events = new LinkedBlockingQueue<>();
    private final AtomicLong ids = new AtomicLong();
    private final long mostChars;
    private final Predicate<String> keepsEvents;
    private final Consumer<String> heard;
    private volatile WebSocket socket;
    private volatile IOException failure;
    private final Object sending = new Object();
    // completed when the connection has ended, for whatever reason
    private final CompletableFuture<Void> ended = new CompletableFuture<>();
    // the last message sent, which the next waits for
    private CompletableFuture<?> sent = CompletableFuture.completedFuture(null);

    private Cdp(long mostChars, Predicate<String> keepsEvents, Consumer<String> heard) {
        this.mostChars = mostChars;
        this.keepsEvents = keepsEvents;
        this.heard = heard;
    }

    /**
     * Connects to a browser.
     *
     * @param client    the client the WebSocket is made with
     * @param endpoint  the endpoint
     * @param deadline  the deadline of the attempt, in {@link System#nanoTime()}
     * @param mostBytes the most bytes of a body dc takes
     * @return the connection
     * @throws IOException          when the browser cannot be reached before the deadline
     * @throws InterruptedException when the thread is interrupted while it connects
     */
    static Cdp connect(HttpClient client, URI endpoint, long deadline, long mostBytes)
            throws IOException, InterruptedException {
        return connect(client, endpoint, deadline, mostBytes, _ -> true, _ -> {
        });
    }

    /**
     * Connects to a browser, keeping its events or not.
     *
     * @param client      the client the WebSocket is made with
     * @param endpoint    the endpoint
     * @param deadline    the deadline of the connection, in {@link System#nanoTime()}
     * @param mostBytes   the most bytes of a body dc takes
     * @param keepsEvents which of the browser's events, by their method, are kept for {@link #event(long)}; every other
     *                    is dropped as it comes
     * @param heard       given every whole message of the browser as it comes, before it is read: for a test, which
     *                    looks for what must never come back; nothing in the plug-in keeps or logs it
     * @return the connection
     * @throws IOException          when the browser cannot be reached before the deadline
     * @throws InterruptedException when the thread is interrupted while it connects
     */
    static Cdp connect(HttpClient client, URI endpoint, long deadline, long mostBytes, Predicate<String> keepsEvents,
                       Consumer<String> heard) throws IOException, InterruptedException {
        Cdp cdp = new Cdp(Math.min(Integer.MAX_VALUE - 8L, 2 * mostBytes + (1 << 20)), keepsEvents, heard);
        long left = remaining(deadline);
        CompletableFuture<WebSocket> connecting = client.newWebSocketBuilder()
                .connectTimeout(Duration.ofNanos(Math.max(1, left)))
                .buildAsync(endpoint, cdp.new Listener());
        try {
            cdp.socket = connecting.get(left, TimeUnit.NANOSECONDS);
            return cdp;
        } catch (InterruptedException e) {
            abandon(connecting);
            throw e;
        } catch (TimeoutException _) {
            abandon(connecting);
            throw new FetchFailedException("The browser did not accept the connection within the attempt's timeout");
        } catch (ExecutionException e) {
            // the endpoint is the operator's configuration: the failure is named by its class, and a browser that
            // answered the handshake by its status
            if (e.getCause() instanceof WebSocketHandshakeException refused) {
                int status = refused.getResponse().statusCode();
                throw new FetchFailedException("The browser responded to the connection with " + status
                        + (status == FORBIDDEN ? ": Lightpanda refuses a Host other than its --advertise-host name, so"
                        + " it is started with the host of the endpoint as that name" : ""));
            }
            throw new FetchFailedException("The browser could not be reached: "
                    + (e.getCause() == null ? "no cause" : e.getCause().getClass().getName()));
        }
    }

    // a connection that is not waited for any more is aborted when it is made
    private static void abandon(CompletableFuture<WebSocket> connecting) {
        connecting.cancel(true);
        connecting.thenAccept(WebSocket::abort);
    }

    private static long remaining(long deadline) {
        return deadline - System.nanoTime();
    }

    /**
     * Sends a command, without waiting for its answer.
     *
     * @param method  the method
     * @param params  the parameters
     * @param session the session of the target it is for, or {@code null} for the browser
     * @return the answer, when it comes
     */
    CompletableFuture<JsonNode> send(String method, ObjectNode params, String session) {
        long id = ids.incrementAndGet();
        ObjectNode message = JSON.createObjectNode().put("id", id).put(METHOD, method);
        message.set("params", params);
        if (session != null) {
            message.put("sessionId", session);
        }
        CompletableFuture<JsonNode> answer = new CompletableFuture<>();
        // waiting first, the failure read after: a failure set before the read is seen here, and one set after it
        // finds the answer waiting and fails it
        waiting.put(id, answer);
        IOException failed = failure;
        if (failed != null) {
            waiting.remove(id);
            answer.completeExceptionally(failed);
            return answer;
        }
        String text = message.toString();
        synchronized (sending) {
            // the WebSocket takes one message at a time: each is sent when the one before it is, or failed
            sent = sent.handle((_, _) -> null).thenCompose(_ -> socket.sendText(text, true))
                    .whenComplete((_, thrown) -> {
                        if (thrown != null) {
                            waiting.remove(id);
                            answer.completeExceptionally(new FetchFailedException("A command could not be sent to the"
                                    + " browser"));
                        }
                    });
        }
        return answer;
    }

    /**
     * Sends a command and waits for its answer until the deadline.
     *
     * @param method   the method
     * @param params   the parameters
     * @param session  the session, or {@code null}
     * @param deadline the deadline, in {@link System#nanoTime()}
     * @return the result of the answer
     * @throws IOException          when the browser refuses the command ({@link Refused}), does not answer in time,
     *                              or the connection fails
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    JsonNode call(String method, ObjectNode params, String session, long deadline)
            throws IOException, InterruptedException {
        return result(method, send(method, params, session), deadline);
    }

    /**
     * The result of an answer, waited for until the deadline.
     *
     * @param method   the method of its command
     * @param answer   the answer
     * @param deadline the deadline, in {@link System#nanoTime()}
     * @return its result
     * @throws IOException          when the browser refused the command, did not answer in time, or the connection
     *                              failed
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    static JsonNode result(String method, CompletableFuture<JsonNode> answer, long deadline)
            throws IOException, InterruptedException {
        JsonNode reply;
        try {
            reply = answer.get(Math.max(0, remaining(deadline)), TimeUnit.NANOSECONDS);
        } catch (TimeoutException _) {
            throw new FetchFailedException("The browser did not respond to " + method + " within the attempt's "
                    + "timeout");
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException failed) {
                throw failed instanceof BodyTooLargeException tooLarge ? new BodyTooLargeException(
                        tooLarge.getMessage()) : new FetchFailedException(failed.getMessage());
            }
            throw new FetchFailedException("The browser's response to " + method + " could not be read");
        }
        JsonNode error = reply.get("error");
        if (error != null) {
            throw new Refused(method, error.path("code").asInt());
        }
        return reply.path("result");
    }

    /**
     * The next event of the browser, waited for until the deadline.
     *
     * @param deadline the deadline, in {@link System#nanoTime()}
     * @return the event, or {@code null} when none came before the deadline
     * @throws IOException          when the connection failed or ended, and no event is left
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    JsonNode event(long deadline) throws IOException, InterruptedException {
        JsonNode event = events.poll(Math.max(0, remaining(deadline)), TimeUnit.NANOSECONDS);
        if (event == ENDED || event == null && failure != null) {
            events.add(ENDED);
            IOException failed = failure;
            if (failed instanceof BodyTooLargeException) {
                throw new BodyTooLargeException(failed.getMessage());
            }
            throw new FetchFailedException(failed == null ? "The connection to the browser ended" : failed.getMessage());
        }
        return event;
    }

    /**
     * Puts an event of the fetcher's own among the browser's, so the thread that reads them wakes for it, in the order
     * it came: what another thread has done for the page (a request admitted) is handled where the page's events are.
     *
     * @param method the method of the event, which names no method of the protocol
     * @param params its parameters
     */
    void wake(String method, ObjectNode params) {
        ObjectNode event = JSON.createObjectNode().put(METHOD, method);
        event.set("params", params);
        events.add(event);
    }

    // the connection fails: every command waiting fails with the same failure, and the thread wakes
    private void fail(IOException failed) {
        synchronized (waiting) {
            if (failure == null) {
                failure = failed;
            }
        }
        IOException first = failure;
        // an answer put before the failure was set is here; one put after it sees the failure in send
        waiting.values().forEach(answer -> answer.completeExceptionally(first));
        waiting.clear();
        events.add(ENDED);
        ended.complete(null);
    }

    /**
     * Waits until the connection has ended: the browser closed it, it failed, or it was closed here.
     *
     * @param deadline the deadline, in {@link System#nanoTime()}
     * @return {@code true} when it ended before the deadline
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    boolean awaitEnd(long deadline) throws InterruptedException {
        try {
            ended.get(Math.max(0, remaining(deadline)), TimeUnit.NANOSECONDS);
            return true;
        } catch (TimeoutException _) {
            return false;
        } catch (ExecutionException _) {
            return true;
        }
    }

    /**
     * Ends the connection with the WebSocket's closing handshake: sends a close and waits, until the deadline, for the
     * browser to answer it or end the connection, then aborts what is left ({@link #close()}). Lightpanda frees the
     * connection's place among those it takes at once ({@code --cdp-max-connections}) only once the page's worker has
     * ended, after its loop has seen the close: it answers a close as that worker ends, while a connection only aborted
     * is freed some time after dc has let go of it, so a slot given back at once can find the browser still full. A
     * connection that has ended already is only closed. An interrupt while it waits aborts the connection at once and
     * is kept on the thread.
     *
     * @param deadline the deadline of the wait, in {@link System#nanoTime()}
     */
    void end(long deadline) {
        try {
            if (!ended.isDone()) {
                synchronized (sending) {
                    sent = sent.handle((_, _) -> null)
                            .thenCompose(_ -> socket.sendClose(WebSocket.NORMAL_CLOSURE, ""))
                            .whenComplete((_, thrown) -> {
                                if (thrown != null) {
                                    fail(new FetchFailedException("The close could not be sent to the browser"));
                                }
                            });
                }
                awaitEnd(deadline);
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } finally {
            close();
        }
    }

    /**
     * Aborts the WebSocket: the browser drops the page, its requests and its cookies.
     */
    @Override
    public void close() {
        fail(new FetchFailedException("The connection to the browser is closed"));
        WebSocket open = socket;
        if (open != null) {
            open.abort();
        }
    }

    // what the browser sends, as whole messages
    private final class Listener implements WebSocket.Listener {

        private final StringBuilder message = new StringBuilder();
        private boolean tooLarge;

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            if (!tooLarge) {
                if (message.length() + (long) data.length() > mostChars) {
                    tooLarge = true;
                    message.setLength(0);
                    message.trimToSize();
                    fail(new BodyTooLargeException("A message of the browser is longer than the maximum body size"
                            + " allows"));
                    webSocket.abort();
                    return null;
                }
                message.append(data);
            }
            if (last && !tooLarge) {
                String text = message.toString();
                message.setLength(0);
                heard.accept(text);
                read(text);
            }
            webSocket.request(1);
            return null;
        }

        private void read(String text) {
            JsonNode node;
            try {
                node = JSON.readTree(text);
            } catch (IOException _) {
                fail(new FetchFailedException("The browser sent a message that is not JSON"));
                return;
            }
            JsonNode id = node.get("id");
            if (id != null && id.canConvertToLong()) {
                CompletableFuture<JsonNode> answer = waiting.remove(id.asLong());
                if (answer != null) {
                    answer.complete(node);
                }
            } else if (node.hasNonNull(METHOD) && keepsEvents.test(node.get(METHOD).asText())) {
                events.add(node);
            }
        }

        @Override
        public CompletionStage<?> onBinary(WebSocket webSocket, java.nio.ByteBuffer data, boolean last) {
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            fail(new FetchFailedException("The browser closed the connection"));
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            fail(new FetchFailedException("The connection to the browser failed: " + error.getClass().getName()));
        }
    }

    /**
     * A command the browser refused, named by its method and the code of the error, never by its message.
     */
    static final class Refused extends FetchFailedException {

        @java.io.Serial
        private static final long serialVersionUID = 1L;

        private final int code;

        Refused(String method, int code) {
            super("The browser refused " + method + " (" + code + ")");
            this.code = code;
        }

        /**
         * The code of the error.
         *
         * @return the code
         */
        int code() {
            return code;
        }
    }

    /**
     * A new object for the parameters of a command.
     *
     * @return the object
     */
    static ObjectNode params() {
        return JSON.createObjectNode();
    }
}
