package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.core.CaseRun.StreamMessage;
import io.descoped.dc.core.CaseShape.Split;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.test.content.RefusingContentStore;
import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.test.simulator.ScriptedSource;
import io.descoped.dc.test.simulator.ScriptedSource.Received;
import io.descoped.dc.test.simulator.Simulator;
import io.descoped.service.provider.api.ProviderConfigurator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.regex.Pattern;

/**
 * Runs a made-up case as a caller runs a specification: every worker is built from the model of the case's text. A case without a fault runs once. A case
 * with a fault runs once with it, then is resumed on the same topic and store with a source that has no fault, and
 * then runs once more without the fault on a store of its own: the stream the resume must end with.
 * <p>
 * A run is awaited for at most {@link #BOUND}: a run that does not end by then is stopped, and is {@code HUNG}. The
 * scripted source is shared by the JVM, as for every test of the engine; a run resets it before it starts.
 */
final class CaseRunner {

    /**
     * How long a run is awaited.
     */
    static final Duration BOUND = Duration.ofSeconds(20);

    private static final String MANIFEST = "manifest.json";
    private static final String BOUNDARY = "boundary=";
    private static final Pattern DATE = Pattern.compile("(?i)date: [^\\n\\]]*");
    private static final Pattern DRAWN = Pattern.compile("boundary=[0-9a-zA-Z-]+");
    // the values of a manifest that differ between two runs of one engine
    private static final Set<String> VARYING = Set.of("correlation-id", "request-duration-nano-time", "date");
    private static final List<String> COMPARED_HEADERS = List.of(CaseText.CASE_HEADER, CaseText.FUNCTION_HEADER);
    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);
    private static final long AFTER_STOP_SECONDS = 5;
    // how many looks in a row, 2 ms apart, must show a quiet source
    private static final int SETTLED_CHECKS = 5;

    private final Map<String, String> configuration = new LinkedHashMap<>();

    /**
     * A runner whose workers send the case's requests to the scripted source of the test server.
     *
     * @param testServer the test server
     */
    CaseRunner(TestUriResolver testServer) {
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        // the back-off after a 429 without Retry-After of a busy host, short
        configuration.put("data.collector.http.backoff.first", "PT0.02S");
        configuration.put("data.collector.http.backoff.max", "PT0.1S");
        configuration.put("data.collector.http.hostMapping",
                Simulator.hostMapping(testServer, EngineCase.ORIGIN, ScriptedSource.NAME));
    }

    /**
     * Runs a case on the engine the switch picks.
     *
     * @param generated the case
     * @return what each run gave
     * @throws InterruptedException when the test is interrupted
     */
    CaseOutcome run(GeneratedCase generated) throws InterruptedException {
        if (!generated.fault().any()) {
            ContentStore store = open();
            try {
                return new CaseOutcome(once(store, generated, generated.text(), generated.workerLimit(),
                        generated.fault()), null, null);
            } finally {
                store.close();
            }
        }
        CaseRun first;
        CaseRun resume;
        ContentStore store = open();
        try {
            first = once(store, generated, generated.text(), generated.workerLimit(), generated.fault());
            resume = once(store, generated, generated.text(), generated.shape().workerLimit(), CaseFault.NONE,
                    true);
        } finally {
            store.close();
        }
        ContentStore own = open();
        try {
            CaseRun reference = once(own, generated, generated.text(), generated.shape().workerLimit(),
                    CaseFault.NONE);
            return new CaseOutcome(first, resume, reference);
        } finally {
            own.close();
        }
    }

    /**
     * Runs the first run of a case alone, with its fault, on a store of its own.
     *
     * @param generated the case
     * @return what the run gave
     * @throws InterruptedException when the test is interrupted
     */
    CaseRun first(GeneratedCase generated) throws InterruptedException {
        ContentStore store = open();
        try {
            return once(store, generated, generated.text(), generated.workerLimit(), generated.fault());
        } finally {
            store.close();
        }
    }

    private ContentStore open() {
        return ProviderConfigurator.configure(ContentStoreInitializer.class, "rawdata", configuration);
    }

    // one run of a text on a store, with the fault given
    private CaseRun once(ContentStore store, GeneratedCase generated, String text, int workerLimit, CaseFault fault)
            throws InterruptedException {
        return once(store, generated, text, workerLimit, fault, false);
    }

    // one run of a text on a store, with the fault given; afterAFault: the run before it on this store ended early
    private CaseRun once(ContentStore store, GeneratedCase generated, String text, int workerLimit, CaseFault fault,
                         boolean afterAFault) throws InterruptedException {
        ScriptedSource source = Simulator.scripted();
        source.reset();
        AtomicReference<Worker> worker = new AtomicReference<>();
        CaseSource answers = new CaseSource(generated.shape(), fault, () -> worker.get().terminate());
        source.script(answers::answer);
        source.answerHeaders(answers::headers);
        ContentStore target = switch (fault.kind()) {
            case STORE_REFUSES -> RefusingContentStore.refusingFrom(store, CaseText.TOPIC, String.valueOf(fault.at()));
            case STOP_AT_PUBLISH -> RunEndPinsTest.stoppingAt(store, CaseText.TOPIC, String.valueOf(fault.at()),
                    () -> worker.get().terminate());
            default -> store;
        };
        boolean streams = generated.shape().split() == Split.STREAM;
        Set<Path> before = streams ? LeftBehindFiles.snapshot() : Set.of();
        AtomicReference<String> status = new AtomicReference<>();
        try {
            CaseShape shape = generated.shape();
            worker.set(build(text, target, workerLimit, shape.threads(),
                    shape.feeds() ? shape.paging().readAhead() : 0, status));
        } catch (RuntimeException e) {
            source.reset();
            return new CaseRun("REFUSED", causes(e), List.of(), List.of(), List.of());
        }
        AtomicReference<Throwable> failure = new AtomicReference<>();
        String end = await(worker.get(), status, failure);
        // every place the run took at a host is given back when it ends
        int places = worker.get().services().get(HostLimiters.class).openPasses();
        if (places != 0) {
            throw new AssertionError(generated + ": a run ended with " + places + " places at a host not given back");
        }
        if (!CaseRun.COMPLETED.equals(end)) {
            settle(source);
        }
        // in the run after one that ended early, a request the client had given up on when the source answered it
        // is one the earlier run left on its way, should it come later still: the resume waits for every answer
        List<Received> givenUp = afterAFault ? source.abandoned() : List.of();
        List<String> requests = source.requests().stream()
                .filter(request -> givenUp.stream().noneMatch(abandoned -> abandoned == request))
                .map(CaseRunner::request).sorted().toList();
        source.reset();
        if (streams) {
            // should a run leave the file of an item stream in the temporary directory (X4), it is deleted
            answers.streamed().forEach(body -> LeftBehindFiles.deleteHolding(before, body));
        }
        return new CaseRun(end, causes(failure.get()), read(store, CaseText.TOPIC), read(store, CaseText.PAGES), requests);
    }

    // A run that failed or was stopped can have sent a request that the source has not got yet when the run returns:
    // the request is on its way, and the source's thread has not read it (seen as a request of the resume, case 34 of
    // seed 404 with one processor: GET /refs/r4 of the failed run counted in the run after it). It is that run's
    // request, so the source is left to get it before its requests are read and the next run starts: nothing in
    // flight, and no new request for a moment
    private static void settle(ScriptedSource source) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(AFTER_STOP_SECONDS);
        int seen = -1;
        int quiet = 0;
        while (quiet < SETTLED_CHECKS) {
            if (System.nanoTime() > deadline) {
                // read on, and a late request would be counted in the next run: say what happened instead
                throw new AssertionError("the source still gets requests " + AFTER_STOP_SECONDS
                        + " s after a run that ended early: " + source.inFlight() + " in flight, " + seen + " got");
            }
            int got = source.requests().size();
            quiet = source.inFlight() == 0 && got == seen ? quiet + 1 : 0;
            seen = got;
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
        }
    }

    private Worker build(String text, ContentStore store, int workerLimit, int threads, int readAhead,
                         AtomicReference<String> status) {
        Map<String, String> settings = new LinkedHashMap<>(configuration);
        if (threads > 0) {
            settings.put("data.collector.worker.threads", String.valueOf(threads));
        }
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(EngineCase.read(text))
                .configuration(settings)
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .workerObserver(new WorkerObserver(observable -> {
                }, (observable, outcome) -> status.set(outcome.name())));
        if (workerLimit > 0) {
            builder.stopAtNumberOfIterations(workerLimit);
        }
        if (readAhead > 0) {
            builder.readAhead(readAhead);
        }
        return builder.build();
    }

    // runs the worker on a thread of its own and waits for it, at most BOUND; a run that does not end is stopped
    private static String await(Worker worker, AtomicReference<String> status, AtomicReference<Throwable> failure)
            throws InterruptedException {
        Thread thread = new Thread(() -> {
            try {
                worker.run();
            } catch (RuntimeException | Error e) {
                failure.set(e);
            }
        }, "comparison-run");
        thread.start();
        thread.join(BOUND.toMillis());
        if (!thread.isAlive()) {
            return status.get() == null ? "ENDED WITHOUT A STATUS" : status.get();
        }
        worker.terminate();
        thread.join(TimeUnit.SECONDS.toMillis(AFTER_STOP_SECONDS));
        if (thread.isAlive()) {
            thread.interrupt();
            thread.join(TimeUnit.SECONDS.toMillis(AFTER_STOP_SECONDS));
        }
        if (thread.isAlive()) {
            // what it still sends and writes would reach the cases after it: end here, with the cause
            throw new AssertionError("a run did not end, " + BOUND.toSeconds() + " s and then a stop and an interrupt"
                    + " after it started: its thread still runs");
        }
        return CaseRun.HUNG;
    }

    /**
     * A failure and its causes, outermost first, each as its class's simple name and its message. The message of a
     * refused answer holds the request's and the answer's headers, and two of them differ between two runs of one
     * engine: the {@code date} of the answer is written as {@code (varies)}, and the boundary of a multipart body as
     * {@code BOUNDARY}.
     *
     * @param failure the failure, or {@code null}
     * @return the chain
     */
    static List<String> causes(Throwable failure) {
        List<String> chain = new ArrayList<>();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            String message = cause.getMessage() == null ? null : DRAWN.matcher(DATE.matcher(cause.getMessage())
                    .replaceAll("date: (varies)")).replaceAll("boundary=BOUNDARY");
            chain.add(cause.getClass().getSimpleName() + ": " + message);
        }
        return chain;
    }

    /**
     * The messages of a topic, in stream order. The runs have ended (a run whose thread does not end fails the test
     * in {@code await}), so every message is there: none is waited for.
     *
     * @param store the store
     * @param topic the topic
     * @return the messages
     */
    static List<StreamMessage> read(ContentStore store, String topic) throws InterruptedException {
        List<StreamMessage> messages = new ArrayList<>();
        try (ContentStreamConsumer consumer = store.contentStream().consumer(topic)) {
            ContentStreamBuffer buffer;
            while ((buffer = consumer.receive(0, TimeUnit.MILLISECONDS)) != null) {
                List<String> contents = new ArrayList<>();
                for (String key : buffer.keys()) {
                    byte[] content = buffer.get(key);
                    contents.add(key + "=" + (MANIFEST.equals(key) ? manifest(content) : new String(content, StandardCharsets.UTF_8)));
                }
                messages.add(new StreamMessage(buffer.position(), contents));
            }
        }
        return messages;
    }

    // the manifest without the values that differ between two runs of one engine
    private static String manifest(byte[] content) {
        try {
            JsonNode manifest = MAPPER.readTree(content);
            mask(manifest);
            return MAPPER.writeValueAsString(MAPPER.treeToValue(manifest, Object.class));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void mask(JsonNode node) {
        if (node instanceof ObjectNode object) {
            for (Iterator<String> names = object.fieldNames(); names.hasNext(); ) {
                String name = names.next();
                JsonNode value = object.get(name);
                if (VARYING.contains(name.toLowerCase(Locale.ROOT))) {
                    object.put(name, "(varies)");
                } else if (value.isTextual() && value.asText().contains(BOUNDARY)) {
                    object.put(name, withoutBoundary(value.asText(), value.asText()));
                } else {
                    mask(value);
                }
            }
        } else {
            node.forEach(CaseRunner::mask);
        }
    }

    // a text with the boundary a content type names written as BOUNDARY: the client draws it at random
    private static String withoutBoundary(String text, String contentType) {
        int boundary = contentType == null ? -1 : contentType.indexOf(BOUNDARY);
        if (boundary < 0) {
            return text;
        }
        String drawn = contentType.substring(boundary + BOUNDARY.length());
        int end = drawn.indexOf(';');
        return text.replace(end < 0 ? drawn : drawn.substring(0, end), "BOUNDARY");
    }

    /**
     * A request as the comparison sees it: its method and target, the headers the specification sets, and its body,
     * with the boundary of a multipart body written as {@code BOUNDARY}, since the client draws it at random.
     *
     * @param request the request
     * @return the request as text
     */
    static String request(Received request) {
        StringBuilder text = new StringBuilder(request.line());
        for (String name : COMPARED_HEADERS) {
            String value = request.header(name);
            if (value != null) {
                text.append(" ").append(name).append("=").append(value);
            }
        }
        String body = withoutBoundary(request.bodyText(), request.header("Content-Type"));
        return body.isEmpty() ? text.toString() : text.append(" body ").append(body.replace("\r\n", "\\r\\n")).toString();
    }

    /**
     * What each run of a case gave.
     *
     * @param first     the first run, with the fault when the case has one
     * @param resume    the resume after it, the stream to its end, or {@code null} for a case without a fault
     * @param reference the run without the fault on a store of its own, or {@code null} for a case without a fault
     */
    record CaseOutcome(CaseRun first, CaseRun resume, CaseRun reference) {

        /**
         * The run without a fault: the reference, or the first run of a case without a fault.
         *
         * @return the run
         */
        CaseRun plain() {
            return reference == null ? first : reference;
        }

        @Override
        public String toString() {
            return "  first run: " + first
                    + (resume == null ? "" : "\n  resume: " + resume)
                    + (reference == null ? "" : "\n  run without the fault: " + reference);
        }
    }
}
