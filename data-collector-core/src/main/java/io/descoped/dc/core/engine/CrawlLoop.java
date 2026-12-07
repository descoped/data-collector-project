package io.descoped.dc.core.engine;

import io.descoped.dc.api.error.ExecutionException;
import io.descoped.dc.api.model.Accept;
import io.descoped.dc.api.model.Crawl;
import io.descoped.dc.api.model.Method;
import io.descoped.dc.api.model.Request;
import io.descoped.dc.api.model.StatusRange;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.core.crawl.CanonicalUrl;
import io.descoped.dc.core.crawl.CommitRecord;
import io.descoped.dc.core.crawl.CrawlEntry;
import io.descoped.dc.core.crawl.CrawlMark;
import io.descoped.dc.core.crawl.CrawlRecord;
import io.descoped.dc.core.crawl.CrawlReplay;
import io.descoped.dc.core.crawl.Frontier;
import io.descoped.dc.core.crawl.RobotsRules;
import io.descoped.dc.core.crawl.RobotsTxt;
import io.descoped.dc.core.crawl.SitemapReport;
import io.descoped.dc.core.crawl.SitemapSeed;
import io.descoped.dc.core.document.ResponseRefusedException;
import io.descoped.dc.core.http.AddressGuard;
import io.descoped.dc.core.limits.HostBlockedException;
import io.descoped.dc.core.limits.RunLimits;
import io.descoped.dc.core.security.Masking;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Predicate;

/**
 * One run of a crawl ({@code crawl 1}): it reads the {@code robots.txt} of each origin of its scope, seeds its frontier
 * F with its URL and its sitemaps' entries, and fetches F in batches, each entry one message of the stream, in F's
 * order, with a commit record of each batch in the page topic.
 * <p>
 * <b>The start.</b> Before it sends anything, the crawl checks the topic: a page topic whose last record is this
 * crawl's (its id and its {@link io.descoped.dc.core.crawl.Fingerprint}) is replayed from its first record
 * ({@link CrawlReplay}), one of another crawl, or a topic with messages and no commit record, fails the run, and a crawl
 * that ended starts nothing. Then it reads {@code robots.txt} of each origin of the scope, in the scope's order, with
 * at least five redirects, through the host limiter: what the answer at the end of its redirects says
 * ({@link RobotsTxt#answered}), a redirect it does not follow being a file that cannot be read. One that cannot be
 * read fails the run, unless the override bypasses its origin; a {@code crawl-delay} longer than
 * {@code data.collector.crawl.max-crawl-delay} fails it, and a shorter one is the host's cap from then.
 * <p>
 * <b>Seeding.</b> F[0] is the crawl's URL, then the entries of its sitemaps ({@link SitemapSeed}), each appended when it
 * is in the scope, robots allows it (or the override), it is not seen and F is not full. Each
 * {@value CommitRecord#MOST_APPENDS} appends are a commit record, and the last one says {@code seeded}. A resumed
 * seeding reads the sitemaps again from the start: what a record appended is seen, and what it reported is not
 * reported again, so the records are the same as a run's that was not stopped.
 * <p>
 * <b>Batches.</b> F is cut into batches of {@value Frontier#BATCH} ({@link Frontier#cut}). Each batch's entries have
 * their slots in the stream in F's order, the slots of a batch behind a gate that the commit of the batch before it
 * opens, so the stream is at most one batch past the last commit record. An entry starts when its batch is cut, a
 * place is free ({@code data.collector.worker.threads}), and it is less than twice the places after the first entry
 * not released. Its record (content key {@code crawl}) is buffered, then its document ({@code document}) when it is of
 * a kind the crawl keeps; the entries are released in F's order, and the run fails at the
 * {@code data.collector.crawl.failures-in-a-row}th entry in a row that failed, before it is released. A batch
 * whose every entry is released commits: its record is written to the page topic, and the next batch's gate opens. The
 * last record, when F is exhausted, says {@code ended}.
 * <p>
 * <b>Resume.</b> A resumed run starts at the batch after the last commit; when the topic's last position is in that
 * batch, its entries up to it are fetched again and not written ({@link CommittedPositions}); when it is in no batch
 * the records reach, the run fails. The task's {@code limit} counts entries started: at it no entry starts, and the
 * batch it cut does not commit.
 * <p>
 * <b>Each entry</b> is a {@code GET} that {@link RequestSender} sends as an {@code api} request (the source's headers,
 * the crawl's login on its origins, the limiter, redirects, the guard, decoding, the most of a body), whose redirects
 * stay in the scope. A block of the host ({@link HostBlockedException}) fails the run, nothing of the entry written.
 * The run's events are a feed's, a batch for a page.
 */
final class CrawlLoop {

    private static final Logger LOG = LoggerFactory.getLogger(CrawlLoop.class);
    // every answer but a 429 or a 5xx is an answer of a crawl: those are tried again, then the entry fails
    private static final List<Accept> ANSWERS = List.of(new Accept(List.of(new StatusRange(100, 428),
            new StatusRange(430, 499)), null));
    // RFC 9309 2.3.1.2: a crawler follows five redirects of robots.txt at least
    private static final int ROBOTS_REDIRECTS = 5;
    private static final String RECORD = "crawl";
    private static final String DOCUMENT = "document";
    private static final String COMMIT = "commit";
    private static final String KIND = "Crawl";
    // the URL of a request of a crawl: a variable, so that a URL is never read as a template
    private static final String URL_VARIABLE = "url";
    private static final Template URL = new Template("${" + URL_VARIABLE + "}");

    private final CrawlPlan plan;
    private final RequestSender sender;
    private final StreamWriter writer;
    private final CommittedPositions committed;
    private final RunLimits limits;
    private final EntryLimit limit;
    private final EngineEvents events;
    private final RunControl control;
    private final int threads;
    private final boolean debug;
    private final Predicate<String> loginGoes;
    private final String id;
    private final RobotsRules robots;
    private final RequestSender.Crawling entries;
    private final RequestSender.Crawling sitemaps;
    private Frontier frontier;
    private long commit;

    /**
     * A crawl's run.
     *
     * @param plan      the crawl, filled in
     * @param sender    what sends its requests
     * @param writer    the writer of the stream
     * @param committed what an earlier run of the topic committed
     * @param limits    the run's limits, which take a host's {@code crawl-delay}
     * @param limit     the task's entry limit
     * @param events    what the run tells
     * @param control   whether the run was stopped
     * @param threads   the run's places ({@code data.collector.worker.threads})
     * @param debug     whether the run logs each answer
     * @param loginGoes whether the crawl's login goes to a URL: to its origins
     */
    CrawlLoop(CrawlPlan plan, RequestSender sender, StreamWriter writer, CommittedPositions committed,
              RunLimits limits, EntryLimit limit, EngineEvents events, RunControl control, int threads, boolean debug,
              Predicate<String> loginGoes) {
        this.plan = plan;
        this.sender = sender;
        this.writer = writer;
        this.committed = committed;
        this.limits = limits;
        this.limit = limit;
        this.events = events;
        this.control = control;
        this.threads = threads;
        this.debug = debug;
        this.loginGoes = loginGoes;
        this.id = plan.crawl().id();
        this.robots = new RobotsRules(plan.robotsAllow());
        // a hop of an entry stays in the scope and where robots.txt allows it, or the override
        this.entries = new RequestSender.Crawling(target -> {
            String canonical = CanonicalUrl.of(target);
            if (canonical == null || !plan.scope().contains(canonical)) {
                return RequestSender.LEFT_SCOPE;
            }
            return robots.check(canonical) == RobotsRules.Verdict.DISALLOWED ? RequestSender.DISALLOWED : null;
        }, 0, true);
        this.sitemaps = new RequestSender.Crawling(target -> {
            String canonical = CanonicalUrl.of(target);
            return canonical != null && plan.scope().origins().contains(CanonicalUrl.origin(canonical)) ? null
                    : RequestSender.LEFT_SCOPE;
        }, 0, false);
    }

    /**
     * Whether this is the run of a crawl.
     *
     * @param function the crawl
     * @return {@code true} when it is
     */
    boolean isOf(Crawl function) {
        return plan.crawl() == function;
    }

    /**
     * Runs the crawl until F is exhausted, the task's limit ends it, or it fails.
     *
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    void run() throws InterruptedException {
        events.feedStarted(id, 0);
        CrawlReplay replay = replay();
        if (replay != null && replay.ended()) {
            LOG.info("The crawl {} ended in an earlier run: nothing is fetched", id);
            return;
        }
        frontier = replay == null ? new Frontier(plan.most()) : replay.frontier();
        commit = replay == null ? 0 : replay.commit();
        readRobots();
        int start = 0;
        if (replay == null || !replay.seeded()) {
            seed(replay);
        } else {
            start = replay.batchEnd();
        }
        if (start < frontier.size()) {
            limit.itemsStep();
            try (TaskGroup group = TaskGroup.independent()) {
                new Batches(group, start).run();
                group.join();
            }
        }
    }

    // the replay of an earlier run's records, or null when the page topic has none; a page topic of another crawl,
    // or one the topic's last position does not agree with, fails the run before anything is sent
    private CrawlReplay replay() throws InterruptedException {
        String last = committed.lastPagePosition();
        String lastEntry = committed.lastEntry();
        if (last == null) {
            if (lastEntry != null) {
                throw new ExecutionException("The topic holds messages, and its page topic no commit record of the"
                        + " crawl " + id + ": give the run a new topic");
            }
            return null;
        }
        if (!isOwn(CrawlMark.parse(last))) {
            throw otherCrawl();
        }
        CrawlReplay replay = new CrawlReplay(new Frontier(plan.most()), lastEntry);
        writer.readPages(last, COMMIT, (position, content) -> {
            CrawlMark mark = CrawlMark.parse(position);
            if (!isOwn(mark)) {
                throw otherCrawl();
            }
            if (content == null) {
                throw new IllegalStateException("A record of the page topic of the crawl " + id + " has no commit");
            }
            CommitRecord record = CommitRecord.parse(content);
            if (record.commit() != mark.commit()) {
                throw new IllegalStateException("A commit record of the crawl " + id + " is not at its mark");
            }
            replay.add(record);
        });
        if (lastEntry != null) {
            int index = replay.lastEntryIndex();
            int next = Math.min(replay.batchEnd() + Frontier.BATCH, replay.frontier().size());
            if (index < 0 || index >= next || !replay.seeded()) {
                throw new ExecutionException("The topic's last position is in no batch of the crawl " + id + " that"
                        + " its page topic reaches: the topic and its page topic do not agree");
            }
        }
        return replay;
    }

    private boolean isOwn(CrawlMark mark) {
        return mark != null && mark.crawl().equals(id) && mark.fingerprint().equals(plan.fingerprint());
    }

    private ExecutionException otherCrawl() {
        return new ExecutionException("The topic holds another crawl than " + id + ", or this crawl with other"
                + " values: give the run a new topic");
    }

    private String mark(long number) {
        return new CrawlMark(id, plan.fingerprint(), number).position();
    }

    // the request of a crawl to a URL, with the crawl's login when it goes there
    private Request request(String url) {
        String login = plan.crawl().login() != null && loginGoes.test(url) ? plan.crawl().login() : null;
        return new Request(id, List.of(), Method.GET, URL, login, null, null, Map.of(), null, null,
                ANSWERS, List.of());
    }

    private static Map<String, Object> url(String url) {
        return Map.of(URL_VARIABLE, url);
    }

    // the robots.txt of each origin of the scope, before anything else is sent
    private void readRobots() {
        RequestSender.Crawling crawling = new RequestSender.Crawling(_ -> null, ROBOTS_REDIRECTS, false);
        for (String origin : plan.scope().origins()) {
            RobotsTxt file;
            RuntimeException failure = null;
            try {
                String robotsTxt = origin + "/robots.txt";
                Fetched fetched = sender.sendForCrawl(request(robotsTxt), url(robotsTxt), AcceptDefaults.ROBOTS,
                        crawling, false);
                file = RobotsTxt.answered(fetched.response().statusCode(), new ByteArrayInputStream(fetched.body()));
                if (debug && LOG.isInfoEnabled()) {
                    LOG.info("The robots.txt of {} answered {}", origin, fetched.response().statusCode());
                }
            } catch (HostBlockedException e) {
                throw e;
            } catch (RuntimeException e) {
                stillRunning(e);
                // no answer after the attempts, a 5xx, a 429, a redirect not followed, a body over the most: a file
                // that cannot be read, which never opens the site
                file = RobotsTxt.unreachable();
                failure = e;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            String host = URI.create(origin).getHost();
            if (file.isUnreachable() && !robots.bypasses(origin)) {
                throw new ExecutionException("The robots.txt of " + host + " cannot be read, so the crawl " + id
                        + " does not start: it obeys a robots.txt it cannot read as one that allows nothing", failure);
            }
            Duration delay = file.crawlDelay().orElse(null);
            if (delay != null && delay.compareTo(plan.settings().maxCrawlDelay()) > 0) {
                throw new ExecutionException("The robots.txt of " + host + " asks for a crawl-delay of "
                        + delay.toSeconds() + " seconds, longer than " + CrawlSettings.MAX_CRAWL_DELAY + " ("
                        + plan.settings().maxCrawlDelay() + ") allows: the crawl " + id + " does not start");
            }
            if (delay != null) {
                limits.crawlDelay(host, delay);
            }
            robots.add(origin, file);
        }
    }

    // a failure that is the run's, not an answer's: the run was stopped or its thread interrupted
    private void stillRunning(RuntimeException failure) {
        if (Thread.currentThread().isInterrupted()) {
            throw failure;
        }
        control.check();
    }

    // F's first entries: the crawl's URL and its sitemaps' entries, in records of at most MOST_APPENDS appends, the
    // last one seeded
    private void seed(CrawlReplay replay) {
        Seeding seeding = new Seeding(replay);
        RobotsRules.Verdict verdict = robots.check(plan.url());
        if (verdict != RobotsRules.Verdict.DISALLOWED) {
            seeding.append(new CrawlEntry(plan.url(), CrawlEntry.Found.START, 0, null,
                    verdict == RobotsRules.Verdict.OVERRIDDEN));
        }
        new SitemapSeed(plan.scope(), robots, this::sitemap, seeding).seed(plan.sitemaps());
        seeding.flush(true);
    }

    // the sink of the seeding: what it appends and reports, written as commit records
    private final class Seeding implements SitemapSeed.Sink {
        private final CrawlReplay replay;
        private final List<CrawlEntry> appended = new ArrayList<>();
        private final List<SitemapReport> reports = new ArrayList<>();

        Seeding(CrawlReplay replay) {
            this.replay = replay;
        }

        @Override
        public Frontier.Fate append(CrawlEntry entry) {
            Frontier.Fate fate = frontier.offer(entry);
            if (fate == Frontier.Fate.APPENDED) {
                appended.add(entry);
                if (appended.size() == CommitRecord.MOST_APPENDS) {
                    flush(false);
                }
            }
            return fate;
        }

        @Override
        public boolean full() {
            return frontier.isFull();
        }

        @Override
        public void reported(SitemapReport report) {
            if (replay == null || !replay.takeReported(report.url())) {
                reports.add(report);
            }
            if (LOG.isInfoEnabled()) {
                LOG.info("The sitemap {} of the crawl {}: {}", Masking.url(report.url()), id,
                        report.outcome().label());
            }
        }

        void flush(boolean seeded) {
            commit++;
            CommitRecord record = new CommitRecord(commit, null, appended, seeded, reports,
                    seeded && frontier.size() == 0);
            writer.pageRecord(mark(commit), COMMIT, record.json());
            appended.clear();
            reports.clear();
        }
    }

    // a sitemap, fetched to a file: its status and its body, or the code of what refused it
    private SitemapSeed.Answer sitemap(String url) {
        Fetched fetched;
        try {
            fetched = sender.sendForCrawl(request(url), url(url), AcceptDefaults.SITEMAP, sitemaps, true);
        } catch (HostBlockedException e) {
            throw e;
        } catch (ResponseRefusedException e) {
            stillRunning(e);
            return new SitemapSeed.Answer(-1, e.code(), null);
        } catch (RuntimeException e) {
            stillRunning(e);
            String code = refusal(e);
            if (code == null) {
                throw new ExecutionException("A sitemap of " + URI.create(url).getHost() + " cannot be read, so the"
                        + " crawl " + id + " cannot know its entries", e);
            }
            return new SitemapSeed.Answer(-1, code, null);
        }
        int status = fetched.response().statusCode();
        if (fetched.file() == null || fetched.file().getFile() == null) {
            fetched.deleteFile();
            return new SitemapSeed.Answer(status, null, new ByteArrayInputStream(fetched.body()));
        }
        try {
            InputStream body = new FilterInputStream(Files.newInputStream(fetched.file().getFile())) {
                @Override
                public void close() throws IOException {
                    try {
                        super.close();
                    } finally {
                        fetched.deleteFile();
                    }
                }
            };
            return new SitemapSeed.Answer(status, null, body);
        } catch (IOException e) {
            fetched.deleteFile();
            throw new UncheckedIOException(e);
        }
    }

    // the code of a request that dc refused before an answer came: a redirect not followed, or an address dc must
    // not reach; null for any other failure
    private static String refusal(RuntimeException failure) {
        if (failure instanceof AddressGuard.AddressRefusedException refused) {
            return refused.refused() ? AddressGuard.REFUSED : null;
        }
        String message = failure.getMessage();
        if (failure instanceof ExecutionException && message != null
                && (message.startsWith("redirect.") || message.startsWith(RequestSender.LEFT_SCOPE + ":")
                || message.startsWith(RequestSender.DISALLOWED + ":"))) {
            return message.substring(0, message.indexOf(':'));
        }
        return null;
    }

    // fetches an entry and buffers its record, and its document when it is stored; whether it failed
    private boolean fetch(CrawlEntry entry, Slot slot) {
        Fetched fetched = null;
        CrawlRecord record;
        try {
            fetched = sender.sendForCrawl(request(entry.url()), url(entry.url()), AcceptDefaults.CRAWL, entries,
                    false);
            record = answered(entry, fetched);
        } catch (HostBlockedException e) {
            throw e;
        } catch (ResponseRefusedException e) {
            stillRunning(e);
            record = new CrawlRecord(entry, ResponseRefusedException.TOO_LARGE.equals(e.code())
                    ? CrawlRecord.Outcome.TOO_LARGE : CrawlRecord.Outcome.REFUSED, null, null, e.code());
        } catch (RuntimeException e) {
            stillRunning(e);
            String code = refusal(e);
            record = code == null ? new CrawlRecord(entry, CrawlRecord.Outcome.FAILED, null, null, null)
                    : new CrawlRecord(entry, CrawlRecord.Outcome.REDIRECT, null, null, code);
            if (code == null && LOG.isInfoEnabled()) {
                LOG.info("An entry of the crawl {} failed: {}", id, Masking.url(entry.url()));
            }
        }
        if (debug && LOG.isInfoEnabled()) {
            LOG.info("The crawl {}: {} {}", id, Masking.url(entry.url()), record.outcome().label());
        }
        writer.record(slot, RECORD, record.json());
        if (record.outcome() == CrawlRecord.Outcome.STORED) {
            writer.document(slot, DOCUMENT, fetched.body(), fetched.info());
        }
        return record.outcome() == CrawlRecord.Outcome.FAILED;
    }

    // the record of an answer: a document stored or not kept, gone, or refused
    private CrawlRecord answered(CrawlEntry entry, Fetched fetched) {
        int status = fetched.response().statusCode();
        if (status >= 200 && status < 300) {
            String kind = fetched.info().kind();
            boolean kept = plan.crawl().keep().isEmpty() || plan.crawl().keep().contains(kind);
            return new CrawlRecord(entry, kept ? CrawlRecord.Outcome.STORED : CrawlRecord.Outcome.NOT_KEPT, status,
                    kind, null);
        }
        return new CrawlRecord(entry, status == 404 || status == 410 ? CrawlRecord.Outcome.GONE
                : CrawlRecord.Outcome.REFUSED, status, null, null);
    }

    // a batch of F, cut: its slots, behind its gate, and how many of them the writer released
    private final class Batch implements Slot.Owner {
        private final int start;
        private final int end;
        private final Slot gate;
        private List<Slot> slots;
        private int released;

        Batch(int start, int end, Slot gate) {
            this.start = start;
            this.end = end;
            this.gate = gate;
        }

        // told on the thread of the crawl, which alone marks slots done and opens gates
        @Override
        public void released(int count) {
            released += count;
            events.positionsCompleted(id, count);
        }

        boolean isReleased() {
            return released == end - start;
        }
    }

    // the batches of a run: entries started in F's order, released in F's order on the crawl's thread, and each batch
    // committed once every entry of it is released
    private final class Batches {
        private final TaskGroup group;
        private final ReentrantLock lock = new ReentrantLock();
        private final Condition changed = lock.newCondition();
        private final ArrayDeque<Batch> cut = new ArrayDeque<>();
        // under the lock: the entries done and not yet released, by index, with whether each failed; the entries
        // running; the first failure of an entry
        private final Map<Integer, Boolean> done = new HashMap<>();
        private int running;
        private Throwable failure;
        // the crawl's thread alone: the next entry to start, the next to release, where the cut batches end, the
        // failed entries in a row, and whether the task's limit ended the starts
        private int next;
        private int released;
        private int cutEnd;
        private boolean first = true;
        private int failedInARow;
        private boolean limited;

        Batches(TaskGroup group, int start) {
            this.group = group;
            this.next = start;
            this.released = start;
            this.cutEnd = start;
        }

        void run() throws InterruptedException {
            while (true) {
                startEntries();
                if (released == next && (limited || cut.isEmpty() && cutEnd >= frontier.size())) {
                    // every entry started is released: F is exhausted, or the limit ended the starts
                    return;
                }
                List<Boolean> failed = await();
                for (Boolean entryFailed : failed) {
                    release(entryFailed);
                }
            }
        }

        // starts entries in F's order while a place is free and the window allows, cutting a batch when the entries
        // cut are all started
        private void startEntries() {
            while (!limited && next < released + 2 * threads && hasPlace()) {
                if (limit.isReached()) {
                    limited = true;
                    return;
                }
                if (next == cutEnd && !cutNext()) {
                    return;
                }
                start(next++);
            }
        }

        private boolean hasPlace() {
            lock.lock();
            try {
                return running < threads;
            } finally {
                lock.unlock();
            }
        }

        // the next batch, when the cut rule allows it now
        private boolean cutNext() {
            int end = Frontier.cut(cutEnd, frontier.size(), cut.isEmpty());
            if (end < 0) {
                return false;
            }
            List<String> positions = new ArrayList<>(end - cutEnd);
            for (int i = cutEnd; i < end; i++) {
                positions.add(frontier.get(i).position());
            }
            if (first) {
                // the batch after the last commit: the entries up to the topic's last position are committed
                committed.committedInPage(false, positions);
                first = false;
            }
            Slot gate = cut.isEmpty() ? null : StreamWriter.gate();
            Batch batch = new Batch(cutEnd, end, gate);
            batch.slots = writer.expect(positions, batch, gate);
            cut.add(batch);
            cutEnd = end;
            events.pageStarted(id);
            events.positionsExpected(id, end - batch.start);
            return true;
        }

        private void start(int index) {
            CrawlEntry entry = frontier.get(index);
            Slot slot = slot(index);
            lock.lock();
            try {
                running++;
            } finally {
                lock.unlock();
            }
            limit.itemStarted();
            events.itemStarted(KIND, id);
            group.fork(() -> {
                try {
                    control.check();
                    boolean failed = fetch(entry, slot);
                    ended(index, failed, null);
                } catch (RuntimeException | Error e) {
                    ended(index, false, e);
                }
            });
        }

        private Slot slot(int index) {
            for (Batch batch : cut) {
                if (index >= batch.start && index < batch.end) {
                    return batch.slots.get(index - batch.start);
                }
            }
            throw new IllegalStateException("The entry " + index + " of the crawl " + id + " is in no batch cut");
        }

        // an entry ended: done, or failed with an exception that fails the run
        private void ended(int index, boolean failed, Throwable thrown) {
            lock.lock();
            try {
                running--;
                if (thrown != null) {
                    if (failure == null) {
                        failure = thrown;
                    }
                } else {
                    done.put(index, failed);
                }
                changed.signalAll();
            } finally {
                lock.unlock();
            }
        }

        // waits until the next entry to release is done, a place is free for an entry that may start, or an entry
        // failed the run; gives the entries done from the next to release on, in F's order
        private List<Boolean> await() throws InterruptedException {
            boolean startable = !limited && next < released + 2 * threads
                    && (next < cutEnd || Frontier.cut(cutEnd, frontier.size(), cut.isEmpty()) >= 0);
            List<Boolean> inOrder = new ArrayList<>();
            lock.lockInterruptibly();
            try {
                while (failure == null && !done.containsKey(released) && !(startable && running < threads)) {
                    changed.await();
                }
                if (failure != null) {
                    if (failure instanceof Error error) {
                        throw error;
                    }
                    throw (RuntimeException) failure;
                }
                for (int index = released; done.containsKey(index); index++) {
                    inOrder.add(done.remove(index));
                }
            } finally {
                lock.unlock();
            }
            return inOrder;
        }

        // releases the next entry, in F's order, and commits each batch whose entries are all released; the entry
        // that is the last of too many failed ones in a row fails the run first
        private void release(boolean failed) {
            failedInARow = failed ? failedInARow + 1 : 0;
            if (failedInARow >= plan.settings().failuresInARow()) {
                throw new ExecutionException("The crawl " + id + " met " + failedInARow + " entries in a row that"
                        + " failed (" + CrawlSettings.FAILURES_IN_A_ROW + "): the site does not answer, and the run"
                        + " ends at the last of them");
            }
            writer.done(slot(released));
            released++;
            while (!cut.isEmpty() && cut.peekFirst().isReleased()) {
                commitBatch(cut.pollFirst());
            }
        }

        // the commit of a batch: its record, then the gate of the batch after it opens
        private void commitBatch(Batch batch) {
            commit++;
            boolean ended = batch.end == frontier.size();
            CommitRecord record = new CommitRecord(commit, new int[]{batch.start, batch.end}, List.of(), null,
                    List.of(), ended);
            writer.pageRecord(mark(commit), COMMIT, record.json());
            events.pageStepsDone(id);
            events.pageComplete(id);
            frontier.forget(batch.end);
            Batch after = cut.peekFirst();
            if (after != null && after.gate != null) {
                writer.open(after.gate);
            }
        }
    }
}
