package io.descoped.dc.test.recorded;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.test.server.TestUriResolver;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Recorded answers of a source, served by the test server under {@code /recorded/<name>/}, so a specification runs
 * offline. A recording is a folder on the class path, {@code recorded/<name>/}, with a {@code recording.json}: a list
 * of exchanges, each with {@code method}, {@code target} (path and query, as the source sees them), {@code status},
 * {@code headers} (name to values) and {@code body} (a file in the same folder, or none). The same request line may be
 * recorded several times: the answers are given in order, and the last one again once they are used up. A request
 * that has no recorded answer gets 404 and is logged as a miss. Matching ignores the request body, so a request with
 * a random part in its body (a JWT grant) is matched by its line alone.
 * <p>
 * The source's host is replaced by the test server with the setting {@code data.collector.http.hostMapping}, from
 * {@link #hostMapping(TestUriResolver, String, String)}; the manifest keeps the host the specification asked for.
 */
public final class RecordedSource {

    /**
     * The test server path recordings are served under.
     */
    public static final String CONTEXT_PATH = "/recorded";

    private static final Map<String, Recording> RECORDINGS = new ConcurrentHashMap<>();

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
     * Forgets the answers given and the requests seen, so a run starts from the first answer of each request line.
     *
     * @param name the recording's name
     */
    public static void reset(String name) {
        RECORDINGS.remove(name);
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

    static Recording recording(String name) {
        return RECORDINGS.computeIfAbsent(name, Recording::load);
    }

    record Exchange(String method, String target, int status, Map<String, List<String>> headers, String body) {
    }

    record Answer(int status, Map<String, List<String>> headers, byte[] body) {
    }

    static final class Recording {

        private final String name;
        private final Map<String, List<Exchange>> exchanges;
        private final Map<String, Integer> served = new LinkedHashMap<>();
        private final List<String> requests = new ArrayList<>();

        private Recording(String name, Map<String, List<Exchange>> exchanges) {
            this.name = name;
            this.exchanges = exchanges;
        }

        static Recording load(String name) {
            if (!name.matches("[A-Za-z0-9._-]+")) {
                throw new IllegalArgumentException("Not a recording name: " + name);
            }
            try (InputStream in = resource(name, "recording.json")) {
                List<Exchange> list = new ObjectMapper().readValue(in, new TypeReference<List<Exchange>>() {
                });
                Map<String, List<Exchange>> byLine = new LinkedHashMap<>();
                for (Exchange exchange : list) {
                    byLine.computeIfAbsent(line(exchange.method(), exchange.target()), k -> new ArrayList<>()).add(exchange);
                }
                return new Recording(name, byLine);
            } catch (IOException e) {
                throw new UncheckedIOException("Cannot read recording " + name, e);
            }
        }

        static String line(String method, String target) {
            return method.toUpperCase(java.util.Locale.ROOT) + " " + target;
        }

        static InputStream resource(String name, String file) throws IOException {
            String path = "recorded/" + name + "/" + file;
            InputStream in = Thread.currentThread().getContextClassLoader().getResourceAsStream(path);
            if (in == null) {
                in = RecordedSource.class.getClassLoader().getResourceAsStream(path);
            }
            if (in == null) {
                throw new IOException("No resource " + path);
            }
            return in;
        }

        synchronized Answer answer(String method, String target) throws IOException {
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
                }
            }
            Map<String, List<String>> headers = exchange.headers() == null ? Map.of() : exchange.headers();
            return new Answer(exchange.status(), headers, body);
        }

        synchronized List<String> requests() {
            return Collections.unmodifiableList(new ArrayList<>(requests));
        }

        @Override
        public String toString() {
            return "Recording{" + Objects.requireNonNull(name) + "}";
        }
    }
}
