package io.descoped.dc.testkit.simulator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;

/**
 * The recorded answers of a source, so a specification runs offline against what a real source once answered. A
 * recording is a folder with a {@code recording.json}: a list of exchanges, each with {@code method}, {@code target}
 * (the path and query, encoded as the source received them), {@code status}, {@code headers} (each name with its
 * values) and {@code body} (the name of a file in the same folder, or none). The same request line may be recorded
 * several times: the answers are given in order, and the last one again once they are used up. A request that has no
 * recorded answer gets {@code 404} and is listed as a miss. Matching ignores the request's body and headers, so a
 * request with a random part in its body (a signed grant) is matched by its line alone.
 * <pre>{@code
 * RecordedSource brreg = RecordedSource.of(Path.of("src/test/resources/recorded/enhetsregisteret-enheter"),
 *         "https://data.brreg.no");
 * try (SpecificationCase engineCase = SpecificationCase.open().serve(brreg)) {
 *     engineCase.run(text).assertCompleted();
 *     assertEquals(List.of(), brreg.misses());
 * }
 * }</pre>
 * A test can hold request lines back ({@link #hold(String, String)}) until it lets them go, so it decides what happens
 * while such a request is in flight.
 * <p>
 * Stable, as a part of the test kit (docs/developer/testkit.md): from the first SDK release a minor version only adds
 * to it.
 */
public final class RecordedSource implements SimulatedSource {

    /** The file of a recording that lists its exchanges. */
    public static final String RECORDING = "recording.json";

    private static final String MISS = "MISS ";
    // a body's file: one name in the recording's folder, never "." or ".."
    private static final Pattern FILE = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");

    private final Path folder;
    private final List<String> origins;
    private final Map<String, List<Exchange>> exchanges;
    private final Map<String, Integer> served = new HashMap<>();
    private final List<String> requests = new ArrayList<>();
    private final List<ScriptedSource.Hold> holds = new CopyOnWriteArrayList<>();

    private RecordedSource(Path folder, List<String> origins, Map<String, List<Exchange>> exchanges) {
        this.folder = folder;
        this.origins = origins;
        this.exchanges = exchanges;
    }

    /**
     * Reads a recording.
     *
     * @param folder  the recording's folder, with its {@code recording.json} and the files of its bodies
     * @param origins the origins it answers for ({@link #origins()}), such as {@code https://data.brreg.no}; none for a
     *                recording a test maps itself
     * @return the source
     * @throws UncheckedIOException     when the recording cannot be read
     * @throws IllegalArgumentException when an exchange names a body that is not a file of the folder
     */
    public static RecordedSource of(Path folder, String... origins) {
        Objects.requireNonNull(folder, "folder");
        JsonNode list;
        try {
            list = new ObjectMapper().readTree(folder.resolve(RECORDING).toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("The recording " + folder + " cannot be read", e);
        }
        if (list == null || !list.isArray()) {
            throw new IllegalArgumentException("The recording " + folder + " is not a list of exchanges");
        }
        Map<String, List<Exchange>> byLine = new LinkedHashMap<>();
        for (JsonNode node : list) {
            Exchange exchange = Exchange.of(node);
            if (exchange.body() != null && !FILE.matcher(exchange.body()).matches()) {
                throw new IllegalArgumentException("A body must be a file in the recording's folder: "
                        + exchange.body());
            }
            byLine.computeIfAbsent(ScriptedSource.line(exchange.method(), exchange.target()), _ -> new ArrayList<>())
                    .add(exchange);
        }
        return new RecordedSource(folder, List.of(origins), byLine);
    }

    @Override
    public List<String> origins() {
        return origins;
    }

    /**
     * The requests the source got since it was read or {@link #reset()}, in order, each as its method and target; a
     * request without a recorded answer starts with {@code MISS }.
     *
     * @return the request lines
     */
    public synchronized List<String> requests() {
        return List.copyOf(requests);
    }

    /**
     * The requests that had no recorded answer, in order, each as its method and target.
     *
     * @return the request lines, without {@code MISS }
     */
    public synchronized List<String> misses() {
        return requests.stream().filter(line -> line.startsWith(MISS)).map(line -> line.substring(MISS.length()))
                .toList();
    }

    /**
     * Forgets the answers given and the requests got, so a run starts from the first answer of each request line; a
     * held request is answered, and the holds are forgotten.
     */
    public void reset() {
        holds.forEach(ScriptedSource.Hold::release);
        holds.clear();
        synchronized (this) {
            served.clear();
            requests.clear();
        }
    }

    /**
     * Holds back every request of one line, until the hold is released, the source is reset, or for at most 30
     * seconds. The request is listed while it is held.
     *
     * @param method the request's method
     * @param target the request's path and query, as recorded
     * @return the hold
     */
    public ScriptedSource.Hold hold(String method, String target) {
        ScriptedSource.Hold hold = new ScriptedSource.Hold(ScriptedSource.line(method, target));
        holds.add(hold);
        return hold;
    }

    @Override
    public void serve(SourceExchange exchange) throws IOException {
        String line = ScriptedSource.line(exchange.method(), exchange.target());
        Exchange recorded = next(line);
        try {
            for (ScriptedSource.Hold hold : holds) {
                hold.await(line);
            }
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            exchange.answer(503, Map.of("Content-Type", List.of("text/plain")),
                    "Interrupted".getBytes(StandardCharsets.UTF_8));
            return;
        }
        if (recorded == null) {
            exchange.answer(404, Map.of("Content-Type", List.of("text/plain")),
                    ("No recorded response for " + line).getBytes(StandardCharsets.UTF_8));
            return;
        }
        byte[] body = recorded.body() == null ? new byte[0] : Files.readAllBytes(folder.resolve(recorded.body()));
        exchange.answer(recorded.status(), recorded.headers(), body);
    }

    // the recorded exchange of a request line, the next one in order, and the request listed; null for a miss
    private synchronized Exchange next(String line) {
        List<Exchange> candidates = exchanges.get(line);
        if (candidates == null) {
            requests.add(MISS + line);
            return null;
        }
        requests.add(line);
        int index = served.merge(line, 1, Integer::sum) - 1;
        return candidates.get(Math.min(index, candidates.size() - 1));
    }

    /**
     * The source's folder and origins.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "RecordedSource[" + folder + " " + origins + "]";
    }

    // one recorded exchange, as recording.json holds it
    private record Exchange(String method, String target, int status, Map<String, List<String>> headers,
                            String body) {

        static Exchange of(JsonNode node) {
            Map<String, List<String>> headers = new LinkedHashMap<>();
            node.path("headers").properties().forEach(header -> {
                List<String> values = new ArrayList<>();
                header.getValue().forEach(value -> values.add(value.asText()));
                headers.put(header.getKey(), List.copyOf(values));
            });
            JsonNode body = node.path("body");
            return new Exchange(Objects.requireNonNull(node.path("method").textValue(), "an exchange's method"),
                    Objects.requireNonNull(node.path("target").textValue(), "an exchange's target"),
                    node.path("status").asInt(), headers, body.isTextual() ? body.asText() : null);
        }
    }
}
