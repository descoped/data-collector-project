package io.descoped.dc.testkit;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.Processor;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.model.Specification;
import io.descoped.dc.core.executor.DryRun;
import io.descoped.dc.core.executor.SpecificationCheck;
import io.descoped.dc.dsl.model.ReadResult;
import io.descoped.dc.dsl.model.SpecificationReader;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.simulator.SimulatedSource;
import io.descoped.dc.testkit.simulator.SourceExchange;
import io.descoped.dc.testkit.simulator.SourceHost;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * One case of a test of a specification, or of a plug-in a specification uses: the text of a specification, a source
 * the test answers for, and a content store the test reads back. A test asserts what a caller of dc can see: the
 * stream and its pages, the requests the source got, and how each run ended.
 * <pre>{@code
 * class EventsTest {
 *
 *     @Test
 *     void thatEveryEventIsCollected() throws InterruptedException {
 *         try (SpecificationCase events = SpecificationCase.open()) {
 *             events.scripted("https://api.example.com");
 *             events.source().script(request -> Answer.json("""
 *                     {"entries": [{"id": "a"}], "next": null}"""));
 *             events.run(text).assertCompleted();
 *             assertEquals(List.of("a"), events.positions("events"));
 *             assertEquals(List.of("GET /events?page=1"), events.source().lines());
 *         }
 *     }
 * }
 * }</pre>
 * <p>
 * The source is the case's scripted source ({@link #source()}), which a {@link SourceHost} of the case serves on the
 * loopback address, a simulated source that says which origins it answers for ({@link #serve(SimulatedSource...)}),
 * or any URL the test names ({@link #map(String)}), such as a simulator of the test's own on a host of its own. A
 * request goes there when its origin is mapped: {@link #ORIGIN} is mapped to the scripted source from the start, and
 * every other origin a text names is mapped with {@link #scripted(String)}, {@link #serve(SimulatedSource...)} or
 * {@link #map(String)}:
 * <pre>{@code
 * OAuthIssuer issuer = new OAuthIssuer("https://login.example.test", "/tenant").client("dc-collector", SECRET);
 * RecordedSource api = RecordedSource.of(Path.of("src/test/resources/recorded/api"), "https://api.example.com");
 * try (SpecificationCase engineCase = SpecificationCase.open().serve(issuer, api)) {
 *     engineCase.run(text).assertCompleted();
 * }
 * }</pre>
 * <p>
 * <strong>A run of a case reaches no real service by accident.</strong> A request for an origin that is not mapped,
 * and whose host is not a loopback address written as one ({@code 127.0.0.1}, {@code [::1]}; {@code localhost} is a
 * name), fails with {@code address.refused} before anything is sent or its name resolved, and the message names the
 * origin. {@link #allowRealRequests()} lifts this for a case that means to call the real service. The refusal is the
 * case's destination check of dc, which says what it does not see: a mapping is of dc's
 * own requests, so a fetcher of a plug-in that is given a mapped origin connects where it connects; a journey's browser
 * goes where its own redirects and pages lead; and a function, a processor or another plug-in that connects by itself
 * is not asked about.
 * <p>
 * The store is a {@code rawdata} store in memory, opened with the case and closed with it. Every run of the case writes
 * to it, so a second run resumes where the first left off. Each worker has host limits of its own.
 * <p>
 * Nothing waits without a bound: a run is awaited for at most 30 seconds, and {@link #await} for at most 20. Closing
 * the case stops the runs that have not ended and answers every held request.
 * <p>
 * Each case of {@link #open()} has a scripted source and a host of its own, which close with it.
 * <p>
 * A run needs the flags of the JVM dc needs: {@code --enable-preview}, and native access for a secrets client where a
 * text reads a secret.
 */
public class SpecificationCase implements AutoCloseable {

    /**
     * An origin that is mapped to the scripted source from the start, for a text written for a test. Its name never
     * resolves.
     */
    public static final String ORIGIN = "https://source.test";

    private static final Logger LOG = LoggerFactory.getLogger(SpecificationCase.class);
    private static final String HOST_MAPPING = "data.collector.http.host-mapping";
    private static final long RUN_SECONDS = 30;
    private static final long AWAIT_SECONDS = 20;
    // how long close waits for a run once it has interrupted the run's thread
    private static final long INTERRUPTED_SECONDS = 10;
    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    private final ScriptedSource source;
    private final String sourceUrl;
    // the host the case started, which it closes: the scripted source's, or the one it started for the sources it
    // serves; null when the test hosts the scripted source and the case serves no other
    private SourceHost host;
    private final Map<String, String> configuration = new LinkedHashMap<>();
    private final List<String> mappings = new ArrayList<>();
    // the sources the case serves for their origins, and the source of each origin and the name it is served under
    // on the case's host
    private final List<SimulatedSource> served = new ArrayList<>();
    private final Map<String, Served> servedOrigins = new LinkedHashMap<>();
    private final WorkerSettings settings = new WorkerSettings();
    private final ContentStore store;
    private boolean realRequests;
    // each worker the case built, with the status its observer hears; held until the case closes, as a server holds a
    // task it has not started
    private final Set<BuiltWorker> built = Collections.newSetFromMap(new IdentityHashMap<>());
    private final List<Run> runs = new ArrayList<>();

    /**
     * Creates a case on a scripted source that the test hosts itself: the source is reset and a store is opened. A test
     * uses {@link #open()}; a subclass may add to what a case does, and may serve its source on a host of its own.
     *
     * @param source    the scripted source
     * @param sourceUrl the base URL the source is served at, such as {@code http://127.0.0.1:8080/scripted}
     */
    protected SpecificationCase(ScriptedSource source, String sourceUrl) {
        this.source = Objects.requireNonNull(source, "source");
        this.sourceUrl = Objects.requireNonNull(sourceUrl, "sourceUrl");
        source.reset();
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.retry-wait", "PT0S");
        configuration.put(HOST_MAPPING, ORIGIN + "=" + sourceUrl);
        store = ContentStoreProvider.open("rawdata", configuration);
    }

    /**
     * Starts a case, with a scripted source of its own served by a {@link SourceHost} of its own.
     *
     * @return the case
     */
    public static SpecificationCase open() {
        SourceHost host = SourceHost.start();
        try {
            ScriptedSource source = new ScriptedSource();
            host.serve(ScriptedSource.NAME, source);
            SpecificationCase opened = new SpecificationCase(source, host.url(ScriptedSource.NAME));
            opened.host = host;
            return opened;
        } catch (RuntimeException | Error e) {
            // the store did not open, or the host could not serve: the host started is stopped, not left behind
            host.close();
            throw e;
        }
    }

    /**
     * The scripted source, to script and to read the requests it got.
     *
     * @return the source
     */
    public ScriptedSource source() {
        return source;
    }

    /**
     * The base URL the scripted source is served at, which a text may name itself: on the loopback address, written
     * as one, so a run reaches it without a mapping.
     *
     * @return the URL, such as {@code http://127.0.0.1:8080/scripted}
     */
    public String sourceUrl() {
        return sourceUrl;
    }

    /**
     * The store every run of the case writes to.
     *
     * @return the store
     */
    public ContentStore store() {
        return store;
    }

    /**
     * Sends the requests for one more origin to the scripted source.
     *
     * @param origin the origin a text names, such as {@code https://api.example.com}
     * @return this case
     */
    public SpecificationCase scripted(String origin) {
        return map(Objects.requireNonNull(origin, "origin") + "=" + sourceUrl);
    }

    /**
     * Sends the requests for one more origin to the scripted source under a path of their own, so a test tells the
     * origins apart: with the path {@code rest}, a request for {@code https://rest.example.com/items} comes to the
     * source as {@code /rest/items}.
     *
     * @param origin the origin a text names, such as {@code https://rest.example.com}
     * @param under  the path its requests come under: ASCII letters, digits, {@code _} and {@code -}
     * @return this case
     * @throws IllegalArgumentException if the path is not such
     */
    public SpecificationCase scripted(String origin, String under) {
        Objects.requireNonNull(origin, "origin");
        if (!Objects.requireNonNull(under, "under").matches("[A-Za-z0-9_-]+")) {
            throw new IllegalArgumentException("Not a path of a scripted origin: " + under);
        }
        return map(origin + "=" + sourceUrl + "/" + under);
    }

    /**
     * Serves simulated sources for the origins each answers for ({@link SimulatedSource#origins()}): each origin is
     * sent to the case's own host on the loopback address, which gives each request to its source and tells it the
     * origin it was sent to ({@link SourceExchange#origin()}). Each case serves its own instances, so tests that run at
     * once share nothing. A source that answers for more origins once the test has laid it out, such as a
     * {@link io.descoped.dc.testkit.simulator.SimulatedSite}, is asked again each time the case builds a worker. An
     * origin is served or mapped ({@link #map}, {@link #scripted(String)}), never both: the case builds no worker
     * then, and throws {@link IllegalStateException}.
     *
     * @param sources the sources
     * @return this case
     * @throws IllegalArgumentException when an origin is not one ({@code scheme://host[:port]}, http or https), or is
     *                                  served already, or is {@link #ORIGIN}
     */
    public SpecificationCase serve(SimulatedSource... sources) {
        for (SimulatedSource given : sources) {
            Objects.requireNonNull(given, "source");
            synchronized (served) {
                if (served.stream().noneMatch(each -> each == given)) {
                    served.add(given);
                }
            }
            serveOrigins(given);
        }
        return this;
    }

    // serves each origin of a source that is not served yet, under a name of its own on the case's host
    private void serveOrigins(SimulatedSource source) {
        synchronized (served) {
            for (String given : source.origins()) {
                String origin = origin(given);
                Served earlier = servedOrigins.get(origin);
                if (earlier != null) {
                    if (earlier.source() == source) {
                        continue;
                    }
                    throw new IllegalArgumentException("Two sources serve " + origin);
                }
                if (origin.equals(ORIGIN)) {
                    throw new IllegalArgumentException(ORIGIN + " is the scripted source's");
                }
                if (host == null) {
                    host = SourceHost.start();
                }
                String name = "served-" + servedOrigins.size();
                host.serve(name, exchange -> source.serve(new ForOrigin(exchange, origin)));
                servedOrigins.put(origin, new Served(source, name));
            }
        }
    }

    // an origin as dc keys its host mapping: the scheme and host in lower case, a port only when it is not the
    // scheme's own
    static String origin(String given) {
        URI uri;
        try {
            uri = new URI(Objects.requireNonNull(given, "origin"));
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Not an origin: " + given, e);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean noPath = uri.getRawPath() == null || uri.getRawPath().isEmpty() || uri.getRawPath().equals("/");
        if (!(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null || !noPath
                || uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("Not an origin, scheme://host[:port] of http or https: " + given);
        }
        int port = uri.getPort();
        boolean own = port == -1 || scheme.equals("http") && port == 80 || scheme.equals("https") && port == 443;
        return scheme + "://" + uri.getHost().toLowerCase(Locale.ROOT) + (own ? "" : ":" + port);
    }

    /**
     * Adds pairs of the setting {@code data.collector.http.host-mapping}, as they are given: {@code origin=URL}, several
     * joined with {@code ;}.
     *
     * @param pairs the pairs
     * @return this case
     */
    public SpecificationCase map(String pairs) {
        mappings.add(Objects.requireNonNull(pairs, "pairs"));
        return this;
    }

    /**
     * Lets the runs of the workers built from now on send requests to real services: an origin that is not mapped is
     * then the real one. dc's own guard against loopback, private and metadata addresses holds as always.
     *
     * @return this case
     */
    public SpecificationCase allowRealRequests() {
        realRequests = true;
        return this;
    }

    /**
     * Sets a key of configuration for the workers built from now on, such as {@code data.collector.worker.threads}, or
     * {@code data.collector.settings.token}, which a text reads as {@code setting 'token'}.
     *
     * @param key   the key
     * @param value its value
     * @return this case
     */
    public SpecificationCase configure(String key, String value) {
        configuration.put(key, value);
        return this;
    }

    /**
     * Sets keys of configuration for the workers built from now on, each as {@link #configure(String, String)} sets
     * one, in the order the map gives them.
     *
     * @param keys the keys and their values
     * @return this case
     */
    public SpecificationCase configure(Map<String, String> keys) {
        keys.forEach((key, value) -> configure(Objects.requireNonNull(key, "key"),
                Objects.requireNonNull(value, "value")));
        return this;
    }

    /**
     * Gives every worker built from now on a folder of certificate bundles, as the server gives it one: a text's
     * business certificate or an {@code oauth} login's client certificate is a bundle of it, by its name. A test makes
     * a bundle with {@link io.descoped.dc.testkit.key.TestKey#bundle(Path, String)}.
     *
     * @param folder the folder of bundles, each a folder of its own
     * @return this case
     */
    public SpecificationCase certificates(Path folder) {
        settings.certificates = Objects.requireNonNull(folder, "folder");
        return this;
    }

    /**
     * Gives every worker built from now on a clock: the time a feed's pass started and that it carries, and the days
     * a crawl's {@code revisit after} counts, are the clock's, so a test with a simulated source on its own clock gets
     * the same stream each run.
     *
     * @param clock the clock
     * @return this case
     */
    public SpecificationCase clock(Clock clock) {
        settings.clock = Objects.requireNonNull(clock, "clock");
        return this;
    }

    /**
     * Gives a parameter of the text a value, for every worker built from now on, as a task's
     * {@code PUT /tasks?<name>=<value>} does.
     *
     * @param name  the parameter's name
     * @param value its value
     * @return this case
     */
    public SpecificationCase parameter(String name, String value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        settings.parameters.put(name, value);
        return this;
    }

    /**
     * Gives every worker built from now on a header of its requests, as a caller of dc gives a worker one beside the
     * text.
     *
     * @param name  the header's name
     * @param value its value
     * @return this case
     */
    public SpecificationCase header(String name, String value) {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(value, "value");
        settings.headers.put(name, value);
        return this;
    }

    /**
     * Gives every worker built from now on the topic it writes to, in place of the text's.
     *
     * @param topic the topic
     * @return this case
     */
    public SpecificationCase topic(String topic) {
        Objects.requireNonNull(topic, "topic");
        settings.topic = topic;
        return this;
    }

    /**
     * Stops every run built from now on after a number of entries, as a task's {@code limit} does.
     *
     * @param entries how many entries a run writes at most
     * @return this case
     */
    public SpecificationCase limit(int entries) {
        settings.limit = entries;
        return this;
    }

    /**
     * Lets every run built from now on write every entry, as a task without a {@code limit} does: what
     * {@link #limit(int)} set no longer holds.
     *
     * @return this case
     */
    public SpecificationCase noLimit() {
        settings.limit = null;
        return this;
    }

    /**
     * Gives every worker built from now on how many pages of a feed it reads ahead, as a task's {@code read-ahead}
     * does.
     *
     * @param pages the pages, from 0
     * @return this case
     */
    public SpecificationCase readAhead(int pages) {
        settings.readAhead = pages;
        return this;
    }

    /**
     * Gives every crawl built from now on the topic of an earlier crawl, which it compares with, as a task's
     * {@code previous} does.
     *
     * @param topic the earlier crawl's topic
     * @return this case
     */
    public SpecificationCase previous(String topic) {
        Objects.requireNonNull(topic, "topic");
        settings.previous = topic;
        return this;
    }

    /**
     * Registers a processor's class with every worker built from now on, which a {@code process} step names by its
     * qualified name, as an application that embeds dc registers one.
     *
     * @param processor the processor's class
     * @return this case
     */
    public SpecificationCase processor(Class<? extends Processor> processor) {
        Objects.requireNonNull(processor, "processor");
        settings.processors.add(processor);
        return this;
    }

    /**
     * Gives the workers a secrets provider that holds the secrets, written to files of the directory. The test's JVM
     * allows the secrets client its native access. Secrets of one line each are one file of the provider
     * {@code safe-configuration}, which can also write a secret back, as a login whose refresh token rotates needs. A
     * value of more than one line, such as a key as PEM ({@link io.descoped.dc.testkit.key.TestKey#pem()}), makes the
     * provider {@code mounted}, a file for each secret that holds it exactly as given, which cannot write one back.
     *
     * @param directory where the files of secrets are written, such as a JUnit temporary directory
     * @param secrets   each secret's name and value
     * @return this case
     */
    public SpecificationCase secrets(Path directory, Map<String, String> secrets) {
        if (secrets.values().stream().anyMatch(value -> value.contains("\n") || value.contains("\r"))) {
            Path folder = directory.resolve("dc-secrets");
            try {
                Files.createDirectories(folder);
                for (Map.Entry<String, String> secret : secrets.entrySet()) {
                    Path file = folder.resolve(secret.getKey()).normalize();
                    if (!file.getParent().equals(folder)) {
                        throw new IllegalArgumentException("A secret's name must be a file name: " + secret.getKey());
                    }
                    Files.writeString(file, secret.getValue(), StandardCharsets.UTF_8);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            configure("data.collector.secrets.provider", "mounted");
            return configure("data.collector.secrets.mounted.directory", folder.toString());
        }
        StringBuilder text = new StringBuilder();
        secrets.forEach((name, value) -> text.append(name).append('=').append(value).append('\n'));
        Path file = directory.resolve("dc.secrets");
        try {
            Files.writeString(file, text, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        configure("data.collector.secrets.provider", "safe-configuration");
        return configure("data.collector.secrets.property-resource-path", file.toString());
    }

    /**
     * Binds a secret a text reads as a value ({@code secret 'name'}), or a signer's key, to the origins of the requests
     * it may go into, as an operator does ({@code data.collector.credentials.<name>.origins}).
     *
     * @param secret  the name of the secret
     * @param origins the origins
     * @return this case
     */
    public SpecificationCase bindOrigins(String secret, String... origins) {
        return configure("data.collector.credentials." + secret + ".origins", String.join(",", origins));
    }

    /**
     * Binds a credential of an {@code oauth} login to the issuers it may go to, as an operator does
     * ({@code data.collector.credentials.<name>.issuers}).
     *
     * @param credential the name of the credential: a certificate bundle, a key or a client secret
     * @param issuers    the issuers
     * @return this case
     */
    public SpecificationCase bindIssuers(String credential, String... issuers) {
        return configure("data.collector.credentials." + credential + ".issuers", String.join(",", issuers));
    }

    /**
     * The model of a text; a text with a diagnostic fails the test with it.
     *
     * @param text the text of a specification
     * @return the model
     */
    public static Specification read(String text) {
        ReadResult read = SpecificationReader.read("case.dc", text, SpecificationCheck.language());
        if (read.hasErrors()) {
            fail("the specification has diagnostics: " + read.diagnostics());
        }
        return read.specification();
    }

    /**
     * Tries one page of a request function or a feed against an answer, as dc's dry run does: nothing is sent and
     * nothing stored. The dry run reads the case's configuration.
     *
     * @param text     the text of the specification
     * @param function the id of the function
     * @param answer   what the function's request is answered with, such as {@code Answer.json(page)}
     * @return what the page would do
     */
    public TriedPage dryRun(String text, String function, ScriptedSource.Answer answer) {
        return dryRun(text, function, answer, Map.of(), Map.of());
    }

    /**
     * Tries one page against an answer, with values for the specification's parameters and the function's.
     *
     * @param text       the text of the specification
     * @param function   the id of the function
     * @param answer     what the function's request is answered with
     * @param parameters the values of the specification's parameters, as a task gives them
     * @param arguments  the values of the function's parameters, as a call gives them
     * @return what the page would do
     */
    public TriedPage dryRun(String text, String function, ScriptedSource.Answer answer,
                            Map<String, String> parameters, Map<String, ?> arguments) {
        Map<String, List<String>> headers = answer.contentType() == null
                ? Map.of() : Map.of("Content-Type", List.of(answer.contentType()));
        DryRun.Result result = DryRun.run(read(text), function,
                new DryRun.SavedResponse(answer.status(), headers, answer.body()), parameters, arguments,
                configuration());
        List<TriedPage.Item> items = result.items().stream().map(item -> {
            Map<String, String> stored = new LinkedHashMap<>();
            item.stored().forEach(content -> stored.put(content.key(), content.text()));
            return new TriedPage.Item(item.position(), stored);
        }).toList();
        DryRun.SentRequest request = result.request();
        return new TriedPage(request == null ? null : request.method(), request == null ? null : request.url(),
                request == null ? Map.of() : request.headers(), items,
                result.next() == null ? null : String.valueOf(result.next()), result.endOfStream(), result.keptPage(),
                result.failure());
    }

    /**
     * Sends the one request of a request function, or of a feed's first page, to the case's sources, as a run of the
     * case would send it, and gives what was answered, as dc's probe does: no step runs and nothing is stored.
     *
     * @param text     the text of the specification
     * @param function the id of the function
     * @return the request sent and the answer, or why there is none
     */
    public Probed probe(String text, String function) {
        return probe(text, function, Map.of(), Duration.ofSeconds(30));
    }

    /**
     * Sends the one request of a function, with values for the function's parameters and a time it may take.
     *
     * @param text      the text of the specification
     * @param function  the id of the function
     * @param arguments the values of the function's parameters, as a call gives them
     * @param within    how long the probe may take
     * @return the request sent and the answer, or why there is none
     */
    public Probed probe(String text, String function, Map<String, ?> arguments, Duration within) {
        return CaseWorkers.probe(this, read(text), store, function, arguments, within);
    }

    /**
     * Builds the worker of a text on the case's store, with what the case gives a worker, and does not run it: for
     * what a build alone does or refuses.
     *
     * @param text the text of the specification
     * @return the worker, which {@link #start(BuiltWorker)} runs
     */
    public BuiltWorker build(String text) {
        return build(read(text), store);
    }

    /**
     * Builds a worker of a model on a store, with what the case gives a worker, and does not run it.
     *
     * @param model the model of a specification, such as {@link #read(String)} gives
     * @param store the store the worker writes to
     * @return the worker
     */
    public BuiltWorker build(Specification model, ContentStore store) {
        BuiltWorker worker = CaseWorkers.build(this, model, store);
        built.add(worker);
        return worker;
    }

    /**
     * Starts a worker the case built, on a thread of its own.
     *
     * @param worker the worker
     * @return the run
     */
    public Run start(BuiltWorker worker) {
        if (!built.contains(worker)) {
            throw new IllegalArgumentException("The case did not build this worker, or is closed");
        }
        Run run = Run.start(worker);
        runs.add(run);
        return run;
    }

    /**
     * Starts a run of a specification on its own thread, on the case's store.
     *
     * @param text the text of the specification
     * @return the run
     */
    public Run start(String text) {
        return start(build(read(text), store));
    }

    /**
     * Starts a run of a specification on its own thread, on a given store.
     *
     * @param text  the text of the specification
     * @param store the store the run writes to, such as the case's store wrapped
     * @return the run
     */
    public Run start(String text, ContentStore store) {
        return start(build(read(text), store));
    }

    /**
     * Starts a run of a model on its own thread, on the case's store: one model the test keeps can run more than once,
     * and in more than one run at once.
     *
     * @param model the model of a specification
     * @return the run
     */
    public Run start(Specification model) {
        return start(build(model, store));
    }

    /**
     * Runs a specification on the case's store until it ends.
     *
     * @param text the text of the specification
     * @return how it ended
     * @throws InterruptedException when the test is interrupted
     */
    public Ending run(String text) throws InterruptedException {
        return start(text).awaitEnd();
    }

    /**
     * Runs a specification on a given store until it ends.
     *
     * @param text  the text of the specification
     * @param store the store the run writes to
     * @return how it ended
     * @throws InterruptedException when the test is interrupted
     */
    public Ending run(String text, ContentStore store) throws InterruptedException {
        return start(text, store).awaitEnd();
    }

    /**
     * The messages of a topic of the case's store, in stream order: what is there once the case's runs have ended, and
     * while one runs, what comes until none does within a second.
     *
     * @param topic the topic
     * @return the messages
     * @throws InterruptedException when the test is interrupted
     */
    public List<Message> messages(String topic) throws InterruptedException {
        boolean running = runs.stream().anyMatch(run -> run.thread().isAlive());
        return Message.read(store, topic, running ? Duration.ofSeconds(1) : Duration.ZERO);
    }

    /**
     * The positions of a topic of the case's store, in stream order.
     *
     * @param topic the topic
     * @return the positions
     * @throws InterruptedException when the test is interrupted
     */
    public List<String> positions(String topic) throws InterruptedException {
        return messages(topic).stream().map(Message::position).toList();
    }

    /**
     * The paging values of the pages the feeds completed, which dc keeps in {@code <topic>-pages}, in stream order,
     * each as its text: the {@code page} of the mark of each record of a page.
     *
     * @param topic the topic of the entries
     * @return the paging values
     * @throws InterruptedException when the test is interrupted
     */
    public List<String> pages(String topic) throws InterruptedException {
        return pageMarks(messages(topic + "-pages")).stream().map(mark -> mark.path("page").asText()).toList();
    }

    // the marks of the records of pages of a page topic, in stream order: the content mark of each message whose
    // position is of the kind page
    private static List<JsonNode> pageMarks(List<Message> records) {
        List<JsonNode> marks = new ArrayList<>();
        for (Message message : records) {
            try {
                if (!"page".equals(MAPPER.readTree(message.position()).path("kind").asText())) {
                    continue;
                }
                JsonNode mark = MAPPER.readTree(message.contents().get("mark"));
                assertTrue(mark != null && mark.path("page").isValueNode() && !mark.path("page").isNull(),
                        () -> "not the record of a page of a feed: " + message.position());
                marks.add(mark);
            } catch (IOException e) {
                throw new UncheckedIOException("not a record of a page topic: " + message.position(), e);
            }
        }
        return marks;
    }

    /**
     * Interrupts a run of a specification at a position and resumes it, and asserts that the stream keeps dc's
     * guarantees. The specification runs three times: undisturbed, on a store of its own; on the case's store, which
     * refuses the publish of the position, so the run fails there; and again on the case's store, which resumes it.
     * Then {@link StreamGuarantees#broken} finds nothing, nothing at or after the refused position was written by the
     * run that was refused, and no page is kept twice. The source answers each run as it answered the first.
     * <p>
     * A {@code store} inside an entry's {@code each} that stores the page stores the page the entry came on, which a
     * resume may ask for differently: such a text does not resume to the same contents.
     *
     * @param text     the text of the specification
     * @param topic    the topic it writes to, empty on the case's store
     * @param position the position the store refuses, one the specification writes
     * @throws InterruptedException when the test is interrupted
     */
    public void assertResumes(String text, String topic, String position) throws InterruptedException {
        assertEquals(List.of(), positions(topic), "the topic " + topic + " is empty before the first run");
        List<Message> reference;
        try (ContentStore own = ContentStoreProvider.open("rawdata", configuration())) {
            run(text, own).assertCompleted();
            reference = Message.read(own, topic, Duration.ZERO);
        }
        assertTrue(reference.stream().anyMatch(message -> message.position().equals(position)),
                () -> "the specification writes the position " + position + " to " + topic);

        Ending refused = run(text, RefusingContentStore.refusingFrom(store, topic, position));
        assertEquals(RunStatus.FAILED, refused.status(), "the run fails where the store refuses the publish");
        List<Message> interrupted = Message.read(store, topic, Duration.ZERO);
        assertFalse(interrupted.stream().anyMatch(message -> message.position().equals(position)),
                "nothing at or after a refused publish is written");

        run(text).assertCompleted();
        assertEquals(List.of(),
                StreamGuarantees.broken(reference, interrupted, Message.read(store, topic, Duration.ZERO)));

        Set<String> kept = new HashSet<>();
        List<String> twice = pageMarks(Message.read(store, topic + "-pages", Duration.ZERO)).stream()
                .map(mark -> mark.path("key").asText() + " " + mark.path("values").asText() + " " + mark.get("page"))
                .filter(page -> !kept.add(page)).toList();
        assertEquals(List.of(), twice, "no page is stored twice");
    }

    /**
     * Waits, at most 20 seconds, for a state the test can see, and fails when it does not come.
     *
     * @param condition the state
     * @param what      what the test waits for
     */
    public static void await(BooleanSupplier condition, String what) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(AWAIT_SECONDS);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
        assertTrue(condition.getAsBoolean(), what);
    }

    /**
     * The runs the case started, in order.
     *
     * @return the runs
     */
    protected List<Run> runs() {
        return List.copyOf(runs);
    }

    /**
     * Stops the runs that have not ended and waits for them, answers every held request, resets the source and closes
     * the store. A run that a stop does not end within its wait (a feed that waits for a page nobody asks for) has its
     * thread interrupted and is waited for a little more, so a failed test leaves no thread behind. An interrupt of
     * the closing thread ends the wait, and is kept.
     */
    @Override
    public void close() {
        try {
            source().releaseAll();
            for (Run run : runs) {
                if (run.thread().isAlive()) {
                    run.stop();
                    run.thread().join(TimeUnit.SECONDS.toMillis(RUN_SECONDS));
                }
                if (run.thread().isAlive()) {
                    run.thread().interrupt();
                    run.thread().join(TimeUnit.SECONDS.toMillis(INTERRUPTED_SECONDS));
                }
            }
            source().reset();
            built.clear();
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
        } finally {
            store.close();
            if (host != null) {
                host.close();
            }
        }
    }

    // dc asks about the origins that are not mapped: the case refuses each but a loopback address, and logs it, as a
    // crawl or a fetcher may go on without the request
    static Optional<String> unmapped(URI origin) {
        if (loopback(origin.getHost())) {
            return Optional.empty();
        }
        String reason = "the test case maps no source for it. Map it, with scripted(\"" + origin + "\") or"
                + " map(...), or call allowRealRequests() to send to the real service";
        LOG.warn("A request for {} is refused: {}", origin, reason);
        return Optional.of(reason);
    }

    private static boolean loopback(String host) {
        if (host == null) {
            return false;
        }
        try {
            return InetAddress.ofLiteral(host.replace("[", "").replace("]", "")).isLoopbackAddress();
        } catch (IllegalArgumentException _) {
            // a name, which is not resolved here
            return false;
        }
    }

    // what the case gives each worker it builds beside the text
    WorkerSettings settings() {
        return settings;
    }

    // whether the case lets its workers reach origins it did not map
    boolean allowsRealRequests() {
        return realRequests;
    }

    // the configuration of a worker built now: the keys, and the pairs of the host mapping joined, the origins of the
    // sources the case serves among them
    Map<String, String> configuration() {
        Map<String, String> all = new LinkedHashMap<>(configuration);
        for (String pairs : mappings) {
            all.merge(HOST_MAPPING, pairs, (mapping, more) -> mapping + ";" + more);
        }
        synchronized (served) {
            served.forEach(this::serveOrigins);
            for (String mapped : mappedOrigins(all.get(HOST_MAPPING))) {
                if (servedOrigins.containsKey(mapped)) {
                    throw new IllegalStateException(mapped + " is both mapped and served: only one source serves an "
                            + "origin");
                }
            }
            servedOrigins.forEach((origin, each) -> all.merge(HOST_MAPPING, origin + "=" + host.url(each.name()),
                    (mapping, more) -> mapping + ";" + more));
        }
        return all;
    }

    // the origins the pairs of a host mapping name, as dc keys them; a pair that names none is dc's to refuse
    private static List<String> mappedOrigins(String mapping) {
        List<String> origins = new ArrayList<>();
        if (mapping == null) {
            return origins;
        }
        for (String pair : mapping.split(";")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                try {
                    origins.add(origin(pair.substring(0, equals).strip()));
                } catch (IllegalArgumentException _) {
                    // not an origin: the worker's build refuses the setting
                }
            }
        }
        return origins;
    }

    // a source the case serves for an origin, and the name the origin is served under on the case's host
    private record Served(SimulatedSource source, String name) {
    }

    // a request of the case's host for one origin of a served source, which tells the source that origin
    private record ForOrigin(SourceExchange exchange, String origin) implements SourceExchange {

        @Override
        public String method() {
            return exchange.method();
        }

        @Override
        public String target() {
            return exchange.target();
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
        public void answer(int status, Map<String, List<String>> headers, byte[] body) throws IOException {
            exchange.answer(status, headers, body);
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
