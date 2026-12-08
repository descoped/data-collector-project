package io.descoped.dc.test.recorded;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.test.server.TestUriResolver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * Recorded answers of a source, served by the test server under {@code /recorded/<name>/}, so a specification runs
 * offline. A recording is a folder on the class path, {@code recorded/<name>/}, with a {@code recording.json}: a list
 * of exchanges, each with {@code method}, {@code target} (path and query, encoded as the source receives them),
 * {@code status}, {@code headers} (name to values) and {@code body} (a file in the same folder, or none). The same
 * request line may be recorded several times: the answers are given in order, and the last one again once they are
 * used up. A request that has no recorded answer, or that names a recording that cannot be read, gets 404 and is
 * listed as a miss. Matching ignores the request body, so a request with a random part in its body (a JWT grant) is
 * matched by its line alone.
 * <p>
 * A test can hold one request line back ({@link #hold(String, String, String)}): its request is listed, then waits
 * for {@link #release(String)}, so the test decides what happens while that request is in flight.
 * <p>
 * The source's host is replaced by the test server with the setting {@code data.collector.http.hostMapping}, from
 * {@link #hostMapping(TestUriResolver, String, String)}; the manifest keeps the host the specification asked for.
 * <p>
 * Stable, as a part of the test kit (docs/sdk.md, "The test kit"): from the first SDK release a minor version only
 * adds to it.
 */
public final class RecordedSource {

    /**
     * The test server path recordings are served under.
     */
    public static final String CONTEXT_PATH = "/recorded";

    private static final Logger LOG = LoggerFactory.getLogger(RecordedSource.class);
    private static final String RESOURCE_ROOT = "recorded";
    // a recording or body file name: one path element, never "." or ".."
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final Map<String, Recording> RECORDINGS = new ConcurrentHashMap<>();
    // a held request that is never released is answered after this long, so a failed test does not hang the server
    private static final int HOLD_SECONDS = 30;

    private RecordedSource() {
    }

    /**
     * The base URL of a recording on the test server.
     *
     * @param testServer the test server
     * @param name       the recording's name, its folder under {@code recorded/}
     * @return the base URL
     */
    public static String baseURL(TestUriResolver testServer, String name) {
        return testServer.testURL(CONTEXT_PATH + "/" + name);
    }

    /**
     * One pair of the host mapping setting: the source's origin, sent to the recording.
     *
     * @param testServer the test server
     * @param origin     the source's origin, such as {@code https://data.brreg.no}
     * @param name       the recording's name
     * @return the pair, {@code origin=baseURL}; join several with {@code ;}
     */
    public static String hostMapping(TestUriResolver testServer, String origin, String name) {
        return origin + "=" + baseURL(testServer, name);
    }

    /**
     * Forgets the answers given and the requests seen, so a run starts from the first answer of each request line; a
     * request that was held is answered.
     *
     * @param name the recording's name
     */
    public static void reset(String name) {
        Recording forgotten = RECORDINGS.remove(name);
        if (forgotten != null) {
            forgotten.release();
        }
    }

    /**
     * The requests the recording received since it was loaded or reset, in order, as {@code METHOD target}; a request
     * without a recorded answer starts with {@code MISS }.
     *
     * @param name the recording's name
     * @return the request lines
     */
    public static List<String> requests(String name) {
        Recording recording = RECORDINGS.get(name);
        return recording == null ? List.of() : recording.requests();
    }

    /**
     * Holds back the answers of one request line of the recording, until {@link #release(String)} or for at most
     * 30 seconds. Call it after {@link #reset(String)}, which forgets it.
     *
     * @param name   the recording's name
     * @param method the request's method
     * @param target the request's target, as recorded
     */
    public static void hold(String name, String method, String target) {
        recording(name).hold(method, target);
    }

    /**
     * Waits until a request for the held line has arrived.
     *
     * @param name    the recording's name
     * @param timeout how long to wait
     * @param unit    the unit of the timeout
     * @return whether a held request has arrived
     * @throws InterruptedException when the waiting thread is interrupted
     */
    public static boolean awaitHeld(String name, long timeout, TimeUnit unit) throws InterruptedException {
        return recording(name).awaitHeld(timeout, unit);
    }

    /**
     * Lets the held requests of the recording be answered, and those that come later.
     *
     * @param name the recording's name
     */
    public static void release(String name) {
        Recording recording = RECORDINGS.get(name);
        if (recording != null) {
            recording.release();
        }
    }

    static Recording recording(String name) {
        return RECORDINGS.computeIfAbsent(name, Recording::load);
    }

    static boolean isName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    record Exchange(String method, String target, int status, Map<String, List<String>> headers, String body) {
    }

    // a request line that is held back: counted down when a request for it arrives, and when the test releases it
    record Hold(String line, CountDownLatch arrived, CountDownLatch released) {
    }

    /**
     * A recorded answer: its status, headers and body; equal by the body's content.
     */
    record Answer(int status, Map<String, List<String>> headers, byte[] body) {

        @Override
        public boolean equals(Object other) {
            return other instanceof Answer(int otherStatus, Map<String, List<String>> otherHeaders, byte[] otherBody)
                    && status == otherStatus && headers.equals(otherHeaders) && Arrays.equals(body, otherBody);
        }

        @Override
        public int hashCode() {
            return Objects.hash(status, headers, Arrays.hashCode(body));
        }

        @Override
        public String toString() {
            return "Answer{status=" + status + ", headers=" + headers + ", body=" + body.length + " bytes}";
        }
    }

    static final class Recording {

        private final String name;
        private final Map<String, List<Exchange>> exchanges;
        private final Map<String, Integer> served = new LinkedHashMap<>();
        private final List<String> requests = new ArrayList<>();
        private final AtomicReference<Hold> hold = new AtomicReference<>();

        private Recording(String name, Map<String, List<Exchange>> exchanges) {
            this.name = name;
            this.exchanges = exchanges;
        }

        // a recording that cannot be read answers nothing, so each of its requests is a miss
        static Recording load(String name) {
            if (!isName(name)) {
                LOG.error("Not a recording name, so every request to it is a miss: {}", name);
                return new Recording(name, Map.of());
            }
            try (InputStream in = resource(name, "recording.json")) {
                List<Exchange> list = new ObjectMapper().readValue(in, new TypeReference<List<Exchange>>() {
                });
                Map<String, List<Exchange>> byLine = new LinkedHashMap<>();
                for (Exchange exchange : list) {
                    if (exchange.body() != null && !isName(exchange.body())) {
                        throw new IOException("A body is a file in the recording's folder: " + exchange.body());
                    }
                    byLine.computeIfAbsent(line(exchange.method(), exchange.target()), k -> new ArrayList<>()).add(exchange);
                }
                return new Recording(name, byLine);
            } catch (IOException e) {
                LOG.error("Cannot read recording {}, so every request to it is a miss", name, e);
                return new Recording(name, Map.of());
            }
        }

        static String line(String method, String target) {
            return method.toUpperCase(Locale.ROOT) + " " + target;
        }

        static InputStream resource(String name, String file) throws IOException {
            String path = String.join("/", RESOURCE_ROOT, name, file);
            InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(path);
            if (in == null) {
                in = RecordedSource.class.getClassLoader().getResourceAsStream(path);
            }
            if (in == null) {
                throw new IOException("No resource " + path);
            }
            return in;
        }

        synchronized Answer answer(String method, String target) {
            String line = line(method, target);
            List<Exchange> candidates = exchanges.get(line);
            if (candidates == null) {
                requests.add("MISS " + line);
                return null;
            }
            requests.add(line);
            int index = served.merge(line, 1, Integer::sum) - 1;
            Exchange exchange = candidates.get(Math.min(index, candidates.size() - 1));
            byte[] body = new byte[0];
            if (exchange.body() != null) {
                try (InputStream in = resource(name, exchange.body())) {
                    body = in.readAllBytes();
                } catch (IOException e) {
                    throw new UncheckedIOException("Cannot read a body of recording " + name, e);
                }
            }
            Map<String, List<String>> headers = exchange.headers() == null ? Map.of() : exchange.headers();
            return new Answer(exchange.status(), headers, body);
        }

        synchronized List<String> requests() {
            return List.copyOf(requests);
        }

        // a request held by an earlier hold is answered: only one line is held at a time
        void hold(String method, String target) {
            Hold earlier = hold.getAndSet(new Hold(line(method, target), new CountDownLatch(1), new CountDownLatch(1)));
            if (earlier != null) {
                earlier.released().countDown();
            }
        }

        boolean awaitHeld(long timeout, TimeUnit unit) throws InterruptedException {
            Hold held = hold.get();
            return held != null && held.arrived().await(timeout, unit);
        }

        void release() {
            Hold held = hold.get();
            if (held != null) {
                held.released().countDown();
            }
        }

        // waits when the request line is held; called after answer(), so the request is listed while it waits
        void awaitRelease(String method, String target) throws InterruptedException {
            Hold held = hold.get();
            if (held != null && held.line().equals(line(method, target))) {
                held.arrived().countDown();
                if (!held.released().await(HOLD_SECONDS, TimeUnit.SECONDS)) {
                    LOG.error("A held request of recording {} was not released in {} s: {}", name, HOLD_SECONDS, held.line());
                }
            }
        }
    }
}
