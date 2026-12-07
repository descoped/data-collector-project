package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreInitializer;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.core.CrawlShape.SitePage;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerInternals;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.test.server.TestUriResolver;
import io.descoped.dc.test.simulator.SimulatedSite;
import io.descoped.dc.test.simulator.Simulator;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/**
 * Runs a made-up crawl as a caller runs a specification, against the simulated site of the test server
 * ({@link SimulatedSite}): the worker is built from the model of the case's text. A case without a fault runs once. A
 * case with a fault runs once with it (on the site as the fault makes it, with the entry limit, or stopped at its
 * request), then is resumed on the same topic and store, on the site without the fault and with the places of the
 * resume.
 * <p>
 * A run is awaited for at most {@link CaseRunner#BOUND}, and is {@code HUNG} when it does not end by then. The
 * simulated site is shared by the JVM; a run resets it before it starts and after it ends.
 */
final class CrawlRunner {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long AFTER_STOP_SECONDS = 5;
    private static final int SETTLED_CHECKS = 5;

    private final Map<String, String> configuration = new LinkedHashMap<>();

    /**
     * A runner whose workers send the crawl's requests to the simulated site of the test server.
     *
     * @param testServer the test server
     */
    CrawlRunner(TestUriResolver testServer) {
        configuration.put("content.stream.connector", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.hostMapping",
                SimulatedSite.hostMapping(testServer, CrawlShape.WWW, CrawlShape.FILES));
        configuration.put("data.collector.http.request.napOnRetryInMillis", "0");
        configuration.put("data.collector.http.backoff.first", "PT0.01S");
        configuration.put("data.collector.http.backoff.max", "PT0.02S");
        configuration.put("data.collector.http.max-body-bytes", String.valueOf(CrawlShape.MOST_BODY));
        configuration.put("data.collector.limits.crawl-default.spacing", "PT0S");
        configuration.put("data.collector.limits.crawl-default.at-once", "16");
        configuration.put("data.collector.crawl.failures-in-a-row", String.valueOf(CrawlShape.FAILURES_IN_A_ROW));
        configuration.put("data.collector.crawl.robots-override-hosts", "www.site.test");
    }

    /**
     * Runs a case: its first run, and its resume when it has a fault.
     *
     * @param generated the case
     * @return what each run gave
     * @throws InterruptedException when the test is interrupted
     */
    CrawlOutcome run(GeneratedCrawl generated) throws InterruptedException {
        try (ContentStore store = ContentStoreInitializer.open("rawdata", configuration)) {
            CrawlFault fault = generated.fault();
            CrawlRun first = once(store, generated, generated.pages(true), generated.shape().threads(), fault);
            CrawlRun resume = fault.any() ? once(store, generated, generated.pages(false),
                    generated.shape().resumeThreads(), CrawlFault.NONE) : null;
            return new CrawlOutcome(first, resume);
        }
    }

    // one run on a store, on the site as the run sees it, with the fault given
    private CrawlRun once(ContentStore store, GeneratedCrawl generated, Map<String, SitePage> pages, int threads,
                          CrawlFault fault) throws InterruptedException {
        SimulatedSite site = Simulator.site();
        site.reset();
        generated.shape().layOut(site, pages);
        AtomicReference<Worker> worker = new AtomicReference<>();
        if (fault.kind() == CrawlFault.Kind.STOP) {
            AtomicInteger requests = new AtomicInteger();
            site.onRequest(_ -> {
                if (requests.incrementAndGet() == fault.at()) {
                    worker.get().terminate();
                }
            });
        }
        AtomicReference<String> status = new AtomicReference<>();
        try {
            worker.set(build(generated.text(), store, threads,
                    fault.kind() == CrawlFault.Kind.ENTRY_LIMIT ? fault.at() : 0, status));
        } catch (RuntimeException e) {
            site.reset();
            return new CrawlRun("REFUSED", CaseRunner.causes(e), List.of(), List.of());
        }
        AtomicReference<Throwable> failure = new AtomicReference<>();
        String end = await(worker.get(), status, failure);
        int places = WorkerInternals.service(worker.get(), HostLimiters.class).openPasses();
        if (places != 0) {
            throw new AssertionError(generated + ": a run ended with " + places + " places at a host not given back");
        }
        if (!CaseRun.COMPLETED.equals(end)) {
            settle(site);
        }
        site.reset();
        return new CrawlRun(end, CaseRunner.causes(failure.get()), stream(store), commits(store));
    }

    private Worker build(String text, ContentStore store, int threads, int limit, AtomicReference<String> status) {
        Map<String, String> settings = new LinkedHashMap<>(configuration);
        settings.put("data.collector.worker.threads", String.valueOf(threads));
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(EngineCase.read(text))
                .configuration(settings)
                .contentStore(store)
                .keepContentStoreOpenOnWorkerCompletion(true)
                .workerObserver(new WorkerObserver(_ -> {
                }, (_, outcome) -> status.set(outcome.name())));
        if (limit > 0) {
            builder.stopAtNumberOfIterations(limit);
        }
        return builder.build();
    }

    // runs the worker on a thread of its own and waits for it, at most the bound; a run that does not end is stopped
    private static String await(Worker worker, AtomicReference<String> status, AtomicReference<Throwable> failure)
            throws InterruptedException {
        Thread thread = new Thread(() -> {
            try {
                worker.run();
            } catch (RuntimeException | Error e) {
                failure.set(e);
            }
        }, "made-up-crawl");
        thread.start();
        thread.join(CaseRunner.BOUND.toMillis());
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
            throw new AssertionError("a crawl did not end, " + CaseRunner.BOUND.toSeconds() + " s and then a stop and"
                    + " an interrupt after it started: its thread still runs");
        }
        return CaseRun.HUNG;
    }

    // a run that failed or was stopped may have sent a request the site has not got yet: the site is left to get it,
    // so that it is not answered by the site of the run after it
    private static void settle(SimulatedSite site) {
        long deadline = System.nanoTime() + Duration.ofSeconds(AFTER_STOP_SECONDS).toNanos();
        int seen = -1;
        int quiet = 0;
        while (quiet < SETTLED_CHECKS && System.nanoTime() < deadline) {
            int got = site.requests().size();
            quiet = got == seen ? quiet + 1 : 0;
            seen = got;
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
        }
    }

    // the messages of the topic, in order: each its position, its record and its document
    private static List<CrawlOracle.Message> stream(ContentStore store) throws InterruptedException {
        List<CrawlOracle.Message> messages = new ArrayList<>();
        try (ContentStreamConsumer consumer = store.contentStream().consumer(CrawlShape.TOPIC)) {
            ContentStreamBuffer buffer;
            while ((buffer = consumer.receive(0, TimeUnit.MILLISECONDS)) != null) {
                byte[] record = buffer.get("crawl");
                messages.add(new CrawlOracle.Message(buffer.position(),
                        record == null ? JSON.createObjectNode().put("missing", "crawl")
                                : (ObjectNode) read(record),
                        buffer.get("document")));
            }
        }
        return messages;
    }

    // the messages of the page topic, in order: each its position and its commit record
    private static List<Commit> commits(ContentStore store) throws InterruptedException {
        List<Commit> commits = new ArrayList<>();
        try (ContentStreamConsumer consumer = store.contentStream().consumer(CrawlShape.PAGES)) {
            ContentStreamBuffer buffer;
            while ((buffer = consumer.receive(0, TimeUnit.MILLISECONDS)) != null) {
                byte[] commit = buffer.get("commit");
                commits.add(new Commit(buffer.position(), commit == null ? null : read(commit)));
            }
        }
        return commits;
    }

    private static JsonNode read(byte[] json) {
        try {
            return JSON.readTree(json);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * A message of the page topic.
     *
     * @param position its position, the crawl's mark
     * @param record   its commit record, or {@code null} when it has none
     */
    record Commit(String position, JsonNode record) {
    }

    /**
     * What a caller sees of one run of a made-up crawl.
     *
     * @param end     how it ended: {@code COMPLETED}, {@code FAILED}, {@code CANCELED}, {@code HUNG} or
     *                {@code REFUSED}
     * @param causes  the failure and its causes, outermost first
     * @param stream  the messages of the topic after it
     * @param commits the messages of the page topic after it
     */
    record CrawlRun(String end, List<String> causes, List<CrawlOracle.Message> stream, List<Commit> commits) {

        @Override
        public String toString() {
            StringBuilder text = new StringBuilder(end).append(causes.isEmpty() ? "" : " " + causes);
            for (int i = 0; i < stream.size(); i++) {
                text.append("\n      ").append(i).append(" ").append(stream.get(i));
            }
            commits.forEach(commit -> text.append("\n      commit ").append(commit.record()));
            return text.toString();
        }
    }

    /**
     * What each run of a made-up crawl gave.
     *
     * @param first  the first run, with the fault when the case has one
     * @param resume the resume after it, or {@code null} for a case without a fault
     */
    record CrawlOutcome(CrawlRun first, CrawlRun resume) {

        @Override
        public String toString() {
            return "  first run: " + first + (resume == null ? "" : "\n  resume: " + resume);
        }
    }
}
