package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStoreProvider;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.core.CrawlShape.SitePage;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.executor.WorkerInternals;
import io.descoped.dc.core.executor.WorkerObserver;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.test.source.Sites;
import io.descoped.dc.testkit.simulator.SimulatedSite;
import io.descoped.dc.testkit.simulator.SourceHost;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

/**
 * Runs a made-up crawl as a caller runs a specification, against a simulated site of the runner's own
 * ({@link SimulatedSite}): the worker is built from the model of the case's text. A case without a fault runs once. A
 * case with a fault runs once with it (on the site as the fault makes it, with the entry limit, or stopped at its
 * request), then is resumed on the same topic and store, on the site without the fault and with the places of the
 * resume.
 * <p>
 * A case is recrawled with {@link #recrawl}, on a site where half of the documents have an {@code ETag}.
 * <p>
 * A run is awaited for at most {@link CaseRunner#BOUND}, and is {@code HUNG} when it does not end by then. The
 * site and its host close with the runner; a run resets the site before it starts and after it ends.
 */
final class CrawlRunner implements AutoCloseable {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final long AFTER_STOP_SECONDS = 5;
    private static final int SETTLED_CHECKS = 5;

    private final Map<String, String> configuration = new LinkedHashMap<>();
    private final SimulatedSite site = new SimulatedSite();
    private final SourceHost host = Sites.serve(site);

    /**
     * A runner whose workers send the crawl's requests to its simulated site.
     */
    CrawlRunner() {
        configuration.put("data.collector.content.store", "rawdata");
        configuration.put("rawdata.client.provider", "memory");
        configuration.put("data.collector.http.hostMapping",
                Sites.mapping(host, CrawlShape.WWW, CrawlShape.FILES));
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
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            CrawlFault fault = generated.fault();
            Target target = new Target(store, CrawlShape.TOPIC, null, false);
            CrawlRun first = once(target, generated, generated.pages(true), generated.shape().threads(), fault);
            CrawlRun resume = fault.any() ? once(target, generated, generated.pages(false),
                    generated.shape().resumeThreads(), CrawlFault.NONE) : null;
            return new CrawlOutcome(first, resume);
        }
    }

    /**
     * Crawls a case's site without its fault, and recrawls it, unchanged, into another topic. A case whose fault is an
     * entry limit or a stop is recrawled once more, into a third topic, with that fault, and resumed.
     *
     * @param generated the case
     * @return the runs, or {@code null} for a case whose crawl does not end, which no recrawl compares with
     * @throws InterruptedException when the test is interrupted
     */
    Recrawls recrawl(GeneratedCrawl generated) throws InterruptedException {
        try (ContentStore store = ContentStoreProvider.open("rawdata", configuration)) {
            Map<String, SitePage> pages = generated.pages(false);
            int threads = generated.shape().threads();
            CrawlRun crawl = once(new Target(store, CrawlShape.TOPIC, null, true), generated, pages, threads,
                    CrawlFault.NONE);
            if (!CaseRun.COMPLETED.equals(crawl.end())) {
                return null;
            }
            CrawlRun again = once(new Target(store, "again", CrawlShape.TOPIC, true), generated, pages,
                    generated.shape().resumeThreads(), CrawlFault.NONE);
            CrawlFault fault = generated.fault();
            if (fault.kind() != CrawlFault.Kind.ENTRY_LIMIT && fault.kind() != CrawlFault.Kind.STOP) {
                return new Recrawls(crawl, again, null);
            }
            Target faulted = new Target(store, "faulted", CrawlShape.TOPIC, true);
            once(faulted, generated, pages, threads, fault);
            return new Recrawls(crawl, again, once(faulted, generated, pages, generated.shape().resumeThreads(),
                    CrawlFault.NONE));
        }
    }

    // where a run writes: the store, its topic, the earlier topic of a recrawl, and whether half of the site's
    // documents have an ETag
    private record Target(ContentStore store, String topic, String previous, boolean tagged) {
    }

    // one run on a store, on the site as the run sees it, with the fault given
    private CrawlRun once(Target target, GeneratedCrawl generated, Map<String, SitePage> pages, int threads,
                          CrawlFault fault) throws InterruptedException {
        site.reset();
        generated.shape().layOut(site, pages);
        if (target.tagged()) {
            pages.forEach((url, page) -> {
                if (page.status() == 200 && page.kind() != null && Math.floorMod(url.hashCode(), 2) == 0) {
                    site.page(url, page.page(url).with("ETag", "\"" + url.hashCode() + "\""));
                }
            });
        }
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
            worker.set(build(generated.text(), target, threads,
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
        return new CrawlRun(end, CaseRunner.causes(failure.get()), stream(target.store(), target.topic()),
                commits(target.store(), target.topic() + "-pages"));
    }

    private Worker build(String text, Target target, int threads, int limit, AtomicReference<String> status) {
        Map<String, String> settings = new LinkedHashMap<>(configuration);
        settings.put("data.collector.worker.threads", String.valueOf(threads));
        Worker.WorkerBuilder builder = Worker.newBuilder()
                .specification(EngineCase.read(text))
                .configuration(settings)
                .contentStore(target.store())
                .topic(target.topic())
                .previous(target.previous())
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
    private static List<CrawlOracle.Message> stream(ContentStore store, String topic) throws InterruptedException {
        List<CrawlOracle.Message> messages = new ArrayList<>();
        try (ContentStreamConsumer consumer = store.contentStream().consumer(topic)) {
            ContentStreamBuffer buffer;
            while ((buffer = consumer.receive(0, TimeUnit.MILLISECONDS)) != null) {
                byte[] crawlRecord = buffer.get("crawl");
                messages.add(new CrawlOracle.Message(buffer.position(),
                        crawlRecord == null ? JSON.createObjectNode().put("missing", "crawl")
                                : (ObjectNode) read(crawlRecord),
                        buffer.get("document")));
            }
        }
        return messages;
    }

    // the messages of the page topic, in order: each its position and its commit record
    private static List<Commit> commits(ContentStore store, String pages) throws InterruptedException {
        List<Commit> commits = new ArrayList<>();
        try (ContentStreamConsumer consumer = store.contentStream().consumer(pages)) {
            ContentStreamBuffer buffer;
            while ((buffer = consumer.receive(0, TimeUnit.MILLISECONDS)) != null) {
                byte[] commit = buffer.get("commit");
                byte[] mark = buffer.get("mark");
                commits.add(new Commit(buffer.position(), mark == null ? null : read(mark),
                        commit == null ? null : read(commit)));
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
     * @param position     its position, the record's
     * @param mark         its mark, or {@code null} when it has none
     * @param commitRecord its commit record, or {@code null} when it has none
     */
    record Commit(String position, JsonNode mark, JsonNode commitRecord) {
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
            commits.forEach(commit -> text.append("\n      commit ").append(commit.commitRecord()));
            return text.toString();
        }
    }

    /**
     * A made-up crawl and the recrawls of its unchanged site.
     *
     * @param crawl   the crawl
     * @param again   the recrawl of it
     * @param resumed the recrawl that a fault ended and a run resumed, or {@code null} when the case has no such fault
     */
    record Recrawls(CrawlRun crawl, CrawlRun again, CrawlRun resumed) {

        /**
         * What the recrawls break: a recrawl of an unchanged site gives the crawl's own entries in its order, each with
         * its record, except that what the crawl stored is {@code unchanged}, without the document and with where it
         * is, and the same pages; and a resumed one gives what an uninterrupted one gives.
         *
         * @return what is broken, empty when nothing is
         */
        List<String> broken() {
            List<String> broken = new ArrayList<>();
            if (!CaseRun.COMPLETED.equals(again.end())) {
                broken.add("the recrawl ended " + again.end() + " " + again.causes());
                return broken;
            }
            List<CrawlOracle.Message> expected = crawl.stream();
            if (again.stream().size() != expected.size()) {
                broken.add("the recrawl wrote " + again.stream().size() + " entries, the crawl " + expected.size());
                return broken;
            }
            for (int i = 0; i < expected.size(); i++) {
                String wrong = wrong(expected.get(i), again.stream().get(i));
                if (wrong != null) {
                    broken.add("entry " + i + " of the recrawl " + wrong + ": "
                            + again.stream().get(i).crawlRecord() + " where the crawl has "
                            + expected.get(i).crawlRecord());
                }
            }
            List<JsonNode> commits = again.commits().stream().map(commit -> {
                ObjectNode kept = commit.commitRecord().deepCopy();
                kept.remove("base");
                return (JsonNode) kept;
            }).toList();
            if (!commits.equals(crawl.commits().stream().map(Commit::commitRecord).toList())) {
                broken.add("the recrawl's commits are not the crawl's");
            }
            if (resumed != null && (!resumed.stream().equals(again.stream())
                    || !resumed.commits().stream().map(Commit::commitRecord).toList()
                    .equals(again.commits().stream().map(Commit::commitRecord).toList()))) {
                broken.add("the resumed recrawl gives another stream or other commits: " + resumed);
            }
            return broken;
        }

        private static String wrong(CrawlOracle.Message crawled, CrawlOracle.Message recrawled) {
            ObjectNode entry = recrawled.crawlRecord().deepCopy();
            if (!crawled.position().equals(recrawled.position())) {
                return "is at another position";
            }
            if (!"stored".equals(crawled.crawlRecord().path("outcome").asText())) {
                return recrawled.document() == null && entry.equals(crawled.crawlRecord()) ? null : "differs";
            }
            int status = entry.path("status").asInt();
            if (!"unchanged".equals(entry.path("outcome").asText()) || recrawled.document() != null) {
                return "is not unchanged without a document";
            }
            if (status != 200 && status != 304 || !CrawlShape.TOPIC.equals(entry.path("document").path("topic")
                    .asText()) || !recrawled.position().equals(entry.path("document").path("position").asText())
                    || !sha256(crawled.document()).equals(entry.path("sha-256").asText())) {
                return "does not say where its document is";
            }
            entry.remove(List.of("document", "sha-256", "etag", "last-modified", "final-url"));
            entry.put("outcome", "stored");
            entry.set("status", crawled.crawlRecord().get("status"));
            return entry.equals(crawled.crawlRecord()) ? null : "differs";
        }

        private static String sha256(byte[] document) {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(document));
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        @Override
        public String toString() {
            return "  crawl: " + crawl + "\n  recrawl: " + again + (resumed == null ? "" : "\n  resumed: " + resumed);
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

    /**
     * Stops the runner's host.
     */
    @Override
    public void close() {
        host.close();
    }
}
