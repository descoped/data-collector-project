package io.descoped.dc.core.crawl;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.MetadataContent;
import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.crawl.FollowLinks;
import io.descoped.dc.core.document.DocumentKind;
import io.descoped.dc.core.document.ResponseRefusedException;
import io.descoped.dc.core.engine.AcceptDefaults;
import io.descoped.dc.core.engine.Doc;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.engine.EntryLimit;
import io.descoped.dc.core.engine.Fetched;
import io.descoped.dc.core.engine.MarkValues;
import io.descoped.dc.core.engine.PageRecord;
import io.descoped.dc.core.engine.PageTopic;
import io.descoped.dc.core.engine.QueryRunner;
import io.descoped.dc.core.engine.RecordPosition;
import io.descoped.dc.core.engine.RecordSlot;
import io.descoped.dc.core.engine.Rehearsal;
import io.descoped.dc.core.engine.RequestSender;
import io.descoped.dc.core.engine.RunControl;
import io.descoped.dc.core.engine.Slot;
import io.descoped.dc.core.engine.StartRun;
import io.descoped.dc.core.engine.StreamWriter;
import io.descoped.dc.core.engine.TaskGroup;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.http.AddressGuard;
import io.descoped.dc.core.http.Response;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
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
 * their slots in the stream in F's order, the slots of a batch behind the slot of the commit record of the batch
 * before it ({@link StreamWriter#reserveRecord()}), so the stream is at most one batch past the last commit record. An entry
 * starts when its batch is cut, a place is free ({@code data.collector.worker.threads}), and it is less than twice the
 * places after the first entry not released. Its record (content key {@code crawl}) is buffered, then its document
 * ({@code document}) when it is of a kind the crawl keeps; the entries are released in F's order, and the run fails at
 * the {@code data.collector.crawl.failures-in-a-row}th entry in a row that failed, before it is released. A batch
 * whose every entry is released commits: its record is written to the page topic, and the entries of the next batch
 * follow. The last record, when F is exhausted, says {@code ended}.
 * <p>
 * <b>Resume.</b> A resumed run starts at the batch after the last commit; when the topic's last position is in that
 * batch, its entries up to it are fetched again and not written ({@link TopicState}); when it is in no batch
 * the records reach, the run fails. It goes on counting the entries in a row that failed from the number the last
 * commit record ends with, so a site that is still down fails the resume where the run before it would have gone on
 * failing, whatever the batch it stopped in. The task's {@code limit} counts entries started: at it no entry starts, and the
 * batch it cut does not commit.
 * <p>
 * <b>Each entry</b> is a {@code GET} that {@link RequestSender} sends as an {@code api} request (the source's headers,
 * the crawl's login on its origins, the limiter, redirects, the guard, decoding, the most of a body), whose every
 * redirect stays in the scope and where robots.txt allows it (or the override). A crawl that names a fetcher for its
 * HTML pages ({@code fetch with}) asks for each entry first with a {@code HEAD} through {@code http}, a request of its
 * own at the limiter, whose redirects are followed as the {@code GET}'s: an answer of HTML ({@code Content-Type}), or a
 * {@code 405} or a {@code 501}, is fetched again through the fetcher, and any other answer through {@code http}; a
 * fetcher that ends at another URL than the entry's must end in the scope, where robots.txt allows it. A block of the
 * host ({@link HostBlockedException}) fails the run, nothing of the entry written. The run's events are a feed's, a
 * batch for a page.
 * <p>
 * <b>A recrawl</b> is a run told the topic of an earlier crawl ({@code previous}): the crawl as any other, F built
 * from the text and the site, that writes {@code unchanged} for an entry whose document the earlier crawl has, without
 * the document and with where it is ({@link EarlierCrawl}). Before it sends anything it reads the earlier topics, and
 * fails unless they hold an ended crawl of the same name. An entry is unchanged when its answer is a {@code 2xx} with
 * the bytes it had, a document the crawl would store; and, when the earlier crawl was of the same values
 * ({@link CrawlPlan#base}) and the record lists every link of an HTML page it needs, when a conditional request (the
 * source's {@code ETag} and {@code Last-Modified}, sent to the URL that gave them) is answered {@code 304}, or,
 * with {@code revisit after}, without a request: its sitemap's {@code lastmod} the same, and it was last asked for
 * fewer days than that before this crawl started. The links of a page unchanged without a body are those its earlier
 * record lists, filtered again as of now. With a fetcher, a page it renders (HTML) gets no conditions: a {@code 304}
 * would say that the source's HTML is the same, not what its scripts show, so it is rendered again and compared by its
 * bytes. The {@code HEAD} of any other document carries them, and a {@code 304} there ends the entry. The time a crawl
 * with {@code revisit after} started is kept in its first record, so a resumed run decides as it would have.
 * <p>
 * <b>Directives and links.</b> A page's {@code noindex}, in a robots meta element of an HTML page or an
 * {@code X-Robots-Tag} of any answer, stores no document; its {@code nofollow} follows none of its links; on a URL a
 * prefix of the override takes, neither holds, nor a link's {@code rel="nofollow"}. When the crawl follows links, the
 * links of an HTML page ({@link HtmlLinks}; in the regions its {@code css} query matches, when it names one) are
 * filtered as soon as it is read ({@link LinkFilter}), and the rest in F's order as its entry is released: a link not
 * seen, at most the depth, and within the bound of F and of a page's {@value #MOST_NEW} new entries, is seen at once and
 * appended at its batch's commit, and the final URL of a redirected entry is seen then too, without being appended, so
 * that no link fetches it again. The commit record keeps both, and a resumed run replays them. The record of a page
 * lists its links with their fates.
 */
public final class CrawlLoop implements StartRun {

    /**
     * The argument of a crawl's dry run, and of its probe, that names the URL of its entry, instead of the crawl's URL.
     */
    public static final String URL_ARGUMENT = "url";

    /**
     * The argument of a crawl's dry run that gives the depth of its entry, 0 when it is not given.
     */
    public static final String DEPTH_ARGUMENT = "depth";

    private static final Logger LOG = LoggerFactory.getLogger(CrawlLoop.class);
    // every answer but a 429 or a 5xx is an answer of a crawl: those are tried again, then the entry fails
    private static final List<Accept> ANSWERS = List.of(new Accept(List.of(new StatusRange(100, 428),
            new StatusRange(430, 499)), null));
    // the answers to the HEAD of a crawl that renders that say the source has no HEAD: the entry is rendered
    private static final int METHOD_NOT_ALLOWED = 405;
    private static final int NOT_IMPLEMENTED = 501;
    // RFC 9309 2.3.1.2: a crawler follows five redirects of robots.txt at least
    private static final int ROBOTS_REDIRECTS = 5;
    // the most new entries the links of one page append
    private static final int MOST_NEW = 1024;
    private static final String RECORD = "crawl";
    private static final String DOCUMENT = "document";
    private static final String COMMIT = "commit";
    private static final String KIND = "Crawl";
    private static final int NOT_MODIFIED = 304;
    private static final String ETAG = "etag";
    private static final String LAST_MODIFIED = "last-modified";
    private static final String X_ROBOTS_TAG = "X-Robots-Tag";
    // the URL of a request of a crawl: a variable, so that a URL is never read as a template
    private static final String URL_VARIABLE = "url";
    private static final Template URL = new Template("${" + URL_VARIABLE + "}");

    private final CrawlPlan plan;
    private final RequestSender sender;
    private final StreamWriter writer;
    private final TopicState committed;
    private final RunLimits limits;
    private final EntryLimit limit;
    private final EngineEvents events;
    private final RunControl control;
    private final int threads;
    private final boolean debug;
    private final Predicate<String> loginGoes;
    private final String id;
    private final RobotsRules robots;
    private final LinkFilter links;
    private final QueryRunner queries;
    private final Clock clock;
    private final RequestSender.Crawling entries;
    // the HEAD of an entry of a crawl that renders, with the redirects of an entry, and no size read
    private final RequestSender.Crawling heads;
    private final RequestSender.Crawling sitemaps;
    private Frontier frontier;
    // set before the one entry of a dry run is fetched
    private boolean rehearsing;
    private long commit;
    // of a recrawl, set before the crawl's threads start: what the earlier crawl has, and whether it was of the same
    // values
    private EarlierCrawl earlier;
    private boolean sameValues;
    // of a crawl with revisit after: when it started, which its records keep
    private String started;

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
     * @param queries   what reads the region of a page's links
     * @param clock     what a crawl with {@code revisit after} reads the time of its start from
     */
    public CrawlLoop(CrawlPlan plan, RequestSender sender, StreamWriter writer, TopicState committed, RunLimits limits,
                     EntryLimit limit, EngineEvents events, RunControl control, int threads, boolean debug,
                     Predicate<String> loginGoes, QueryRunner queries, Clock clock) {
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
        this.links = new LinkFilter(plan.scope(), robots);
        this.queries = queries;
        this.clock = clock;
        // a hop of an entry stays in the scope and where robots.txt allows it, or the override
        this.entries = new RequestSender.Crawling(target -> {
            String canonical = CanonicalUrl.of(target);
            if (canonical == null || !plan.scope().contains(canonical)) {
                return RequestSender.LEFT_SCOPE;
            }
            return robots.check(canonical) == RobotsRules.Verdict.DISALLOWED ? RequestSender.DISALLOWED : null;
        }, 0, true, false);
        this.heads = new RequestSender.Crawling(entries.hop(), 0, false, true);
        this.sitemaps = new RequestSender.Crawling(target -> {
            String canonical = CanonicalUrl.of(target);
            return canonical != null && plan.scope().origins().contains(CanonicalUrl.origin(canonical)) ? null
                    : RequestSender.LEFT_SCOPE;
        }, 0, false, false);
    }

    /**
     * Whether this is the run of a crawl.
     *
     * @param function the crawl
     * @return {@code true} when it is
     */
    @Override
    public boolean isOf(Function function) {
        return plan.crawl() == function;
    }

    /**
     * Runs the crawl ({@link #run()}); it reads no page.
     *
     * @param sender not used: a crawl sends its own requests
     * @return {@code null}
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    @Override
    public Fetched run(RequestSender sender) throws InterruptedException {
        run();
        return null;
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
        if (plan.crawl().revisit() != null) {
            started = replay != null && replay.started() != null ? replay.started()
                    : clock.instant().truncatedTo(ChronoUnit.SECONDS).toString();
        }
        // of a recrawl, the earlier crawl is read before anything is sent
        try (EarlierCrawl read = plan.previous() == null ? null : readEarlier()) {
            earlier = read;
            crawl(replay);
        } finally {
            earlier = null;
        }
    }

    // robots.txt, the seeding unless an earlier run ended it, and the batches
    private void crawl(CrawlReplay replay) throws InterruptedException {
        readRobots();
        int start = 0;
        int failing = 0;
        if (replay == null || !replay.seeded()) {
            seed(replay);
        } else {
            start = replay.batchEnd();
            failing = replay.failing();
        }
        if (start < frontier.size()) {
            limit.itemsStep();
            try (TaskGroup group = TaskGroup.independent()) {
                new Batches(group, start, failing).run();
                group.join();
            }
        }
    }

    // the replay of an earlier run's records, or null when the page topic has none; a page topic of another crawl,
    // or one the topic's last position does not agree with, fails the run before anything is sent
    private CrawlReplay replay() throws InterruptedException {
        RecordPosition last = committed.lastRecord();
        String lastEntry = committed.lastEntry();
        if (last == null) {
            if (lastEntry != null) {
                throw new RunFailedException("The topic contains messages, and its page topic no commit record of the"
                        + " crawl " + id + ": give the run a new topic");
            }
            return null;
        }
        if (!isOwn(last)) {
            throw otherCrawl();
        }
        CrawlReplay replay = new CrawlReplay(new Frontier(plan.most()), lastEntry);
        writer.readPages(last.position(), (position, contents) -> {
            RecordPosition at = RecordPosition.parse(position);
            CrawlMark mark = CrawlMark.of(contents.apply(PageTopic.MARK));
            if (at == null || !isOwn(at) || mark == null || !isOwn(mark)) {
                throw otherCrawl();
            }
            byte[] content = contents.apply(COMMIT);
            if (content == null) {
                throw new IllegalStateException("A record of the page topic of the crawl " + id + " has no commit");
            }
            CommitRecord commitRecord = CommitRecord.parse(content);
            if (commitRecord.commit() != mark.commit()) {
                throw new IllegalStateException("A commit record of the crawl " + id + " is not at its mark");
            }
            replay.add(commitRecord);
        });
        if (lastEntry != null) {
            int index = replay.lastEntryIndex();
            int next = Math.min(replay.batchEnd() + Frontier.BATCH, replay.frontier().size());
            if (index < 0 || index >= next || !replay.seeded()) {
                throw new RunFailedException("The topic's last position is in no batch of the crawl " + id + " that"
                        + " its page topic reaches: the topic and its page topic do not agree");
            }
        }
        return replay;
    }

    // what the earlier crawl has: its page topic holds an ended crawl of this name, and its topic its entries
    private EarlierCrawl readEarlier() throws InterruptedException {
        String previous = plan.previous();
        String pages = previous + PageTopic.SUFFIX;
        String last = writer.lastPosition(pages);
        RecordPosition lastRecord = RecordPosition.parse(last);
        if (lastRecord == null || !RecordPosition.COMMIT.equals(lastRecord.kind())) {
            throw noEarlierCrawl();
        }
        AtomicReference<CommitRecord> first = new AtomicReference<>();
        AtomicReference<CommitRecord> latest = new AtomicReference<>();
        AtomicReference<CrawlMark> latestMark = new AtomicReference<>();
        writer.read(pages, last, (position, contents) -> {
            CrawlMark of = CrawlMark.of(contents.apply(PageTopic.MARK));
            byte[] content = contents.apply(COMMIT);
            if (RecordPosition.parse(position) == null || of == null || !of.crawl().equals(id) || content == null) {
                throw noEarlierCrawl();
            }
            CommitRecord commitRecord = CommitRecord.parse(content);
            first.compareAndSet(null, commitRecord);
            latest.set(commitRecord);
            latestMark.set(of);
        });
        CrawlMark mark = latestMark.get();
        if (!latest.get().ended()) {
            throw new RunFailedException("The crawl in the earlier topic " + previous + " has not ended: a recrawl"
                    + " compares with an ended crawl. Resume that crawl until it ends, or name another topic");
        }
        // the first record of a recrawl keeps the fingerprint of its values alone; a crawl's own mark has it else
        String base = first.get().base() != null ? first.get().base() : mark.fingerprint();
        sameValues = base.equals(plan.base());
        if (!sameValues) {
            LOG.info("The earlier crawl of {} had other values than this one: every entry is requested without"
                    + " conditions", id);
        }
        EarlierCrawl read = new EarlierCrawl(previous);
        try {
            String entry = writer.lastPosition(previous);
            if (entry != null) {
                writer.read(previous, entry, (position, contents) -> read.add(position, contents.apply(RECORD),
                        contents.apply(MetadataContent.CONTENT_KEY)));
            }
        } catch (InterruptedException | RuntimeException | Error e) {
            read.close();
            throw e;
        }
        return read;
    }

    private RunFailedException noEarlierCrawl() {
        return new RunFailedException("The earlier topic " + plan.previous() + " contains no crawl " + id + ": a"
                + " recrawl compares with the topic of an ended crawl of the same name");
    }

    private boolean isOwn(CrawlMark mark) {
        return mark != null && mark.crawl().equals(id) && mark.fingerprint().equals(plan.fingerprint());
    }

    // a commit record of this crawl, with this fingerprint: its key is the crawl's
    private boolean isOwn(RecordPosition position) {
        return RecordPosition.COMMIT.equals(position.kind()) && position.key().equals(key());
    }

    // the key of the crawl's records: its id and its fingerprint
    private String key() {
        return MarkValues.key(RECORD, id, plan.fingerprint());
    }

    private RunFailedException otherCrawl() {
        return new RunFailedException("The topic contains another crawl than " + id + ", or this crawl with other"
                + " values: give the run a new topic");
    }

    // the record of a commit, with the commit record beside its mark
    private PageRecord commitPage(long number, CommitRecord commitRecord) {
        ObjectNode fields = new CrawlMark(id, plan.fingerprint(), number).fields();
        ObjectNode summary = JsonNodeFactory.instance.objectNode();
        summary.put("kind", RECORD);
        summary.setAll(fields);
        return new PageRecord(RecordPosition.COMMIT, key(), fields, summary, COMMIT, commitRecord.json(), null);
    }

    // the request of a crawl to a URL through http, with the crawl's login when it goes there
    private Request request(String url) {
        return request(url, null);
    }

    // the request of a crawl to a URL through a fetcher, or through http with the crawl's login when it goes there; a
    // crawl through another fetcher has no login (fetch.credentials)
    private Request request(String url, io.descoped.dc.api.model.api.Fetch fetch) {
        String login = fetch == null && plan.crawl().login() != null && loginGoes.test(url) ? plan.crawl().login()
                : null;
        return new Request(id, List.of(), Method.GET, URL, login, null, fetch, Map.of(), null, null,
                ANSWERS, List.of());
    }

    // the fetcher of an entry whose HEAD through http was answered: an answer of HTML, or a 405 or a 501 (no HEAD),
    // is fetched through the crawl's fetcher, any other through http
    private io.descoped.dc.api.model.api.Fetch fetcher(Fetched head) {
        int status = head.response().statusCode();
        if (status == METHOD_NOT_ALLOWED || status == NOT_IMPLEMENTED) {
            return plan.crawl().fetch();
        }
        boolean html = status >= 200 && status < 300 && DocumentKind.HTML.label().equals(head.info().kind());
        return html ? plan.crawl().fetch() : null;
    }

    private static Map<String, Object> url(String url) {
        return Map.of(URL_VARIABLE, url);
    }

    /**
     * The dry run of one entry: the entry is fetched as a run fetches it, from a client that answers with the saved
     * response, and its record is written to a store that keeps nothing, with its links and their fates against a
     * frontier that holds the entry alone. robots.txt is not read: every URL of the scope is allowed, so no link is
     * {@code disallowed} in a dry run, and the override is not checked against a file. Nothing else is sent: no
     * sitemap, no link, and no redirect is followed.
     *
     * @param url       the URL of the entry, or {@code null} for the crawl's URL
     * @param depth     its depth, from 0
     * @param rehearsal what the dry run tells
     * @throws RunFailedException when the URL is no URL of the scope, or the depth is below 0
     */
    public void rehearse(String url, int depth, Rehearsal rehearsal) {
        String canonical = entryUrl(url, "dry run");
        if (depth < 0) {
            throw new RunFailedException("The depth of the dry run of the crawl " + id + " is below 0");
        }
        for (String origin : plan.scope().origins()) {
            robots.add(origin, RobotsTxt.allowingAll());
        }
        CrawlEntry.Found found;
        if (depth > 0) {
            found = CrawlEntry.Found.LINK;
        } else {
            found = canonical.equals(plan.url()) ? CrawlEntry.Found.START : CrawlEntry.Found.SITEMAP;
        }
        CrawlEntry entry = new CrawlEntry(canonical, found, depth, null, false, null);
        frontier = new Frontier(plan.most());
        frontier.offer(entry);
        List<Slot> slots = writer.expect(List.of(entry.position()), null);
        rehearsal.expected(List.of(entry.position()));
        rehearsing = true;
        Fetch fetch = fetch(entry);
        CrawlRecord crawlRecord = decided(fetch, new ArrayList<>());
        writer.storeRecord(slots.getFirst(), RECORD, crawlRecord.json());
        if (fetch.body() != null) {
            writer.document(slots.getFirst(), DOCUMENT, fetch.body(), fetch.info());
        }
        writer.done(slots.getFirst());
        Links read = crawlRecord.links();
        rehearsal.crawled(new Rehearsal.Crawled(crawlRecord.entry().url(), crawlRecord.entry().depth(),
                crawlRecord.outcome().label(), crawlRecord.status(), crawlRecord.kind(), crawlRecord.code(),
                fetch.directives().noindex(), fetch.directives().nofollow(), crawlRecord.overridden(),
                read == null ? null : read.total(),
                read == null ? List.of() : read.listed().stream()
                        .map(link -> new Rehearsal.Crawled.Link(link.url(), link.fate().label())).toList()));
    }

    /**
     * The probe of the crawl: one entry fetched as a run fetches it, after {@code robots.txt} of each origin of the
     * scope, which holds as in a run. A crawl that names a fetcher sends the {@code HEAD} before it. No sitemap is
     * read, no link is followed and nothing is written.
     *
     * @param url the URL of the entry, or {@code null} for the crawl's URL
     * @return the answer, whatever its status; a 429 or a 5xx fails the probe
     * @throws RunFailedException when the URL is no URL of the scope, or {@code robots.txt} cannot be read or disallows
     *                            it
     */
    public Fetched probe(String url) {
        String canonical = entryUrl(url, "probe");
        readRobots();
        if (robots.check(canonical) == RobotsRules.Verdict.DISALLOWED) {
            throw new RunFailedException(RequestSender.DISALLOWED + ": robots.txt disallows the URL of the probe of the"
                    + " crawl " + id + ", so a run does not fetch it");
        }
        io.descoped.dc.api.model.api.Fetch through = plan.crawl().fetch() == null ? null
                : fetcher(head(canonical, null));
        return get(canonical, through, null);
    }

    // the canonical URL of the one entry of a dry run or a probe: the crawl's, or one given, which is in the scope
    private String entryUrl(String url, String of) {
        String canonical = url == null ? plan.url() : CanonicalUrl.of(url);
        if (canonical == null || !plan.scope().contains(canonical)) {
            throw new RunFailedException("crawl.out-of-scope: The URL of the " + of + " of the crawl " + id + " is "
                    + (canonical == null ? "no http or https URL a crawl can fetch" : "not in its scope"));
        }
        return canonical;
    }

    // the HEAD of an entry of a crawl with a fetcher, through http
    private Fetched head(String url, RequestSender.Conditions conditions) {
        Fetched head = sender.sendForCrawl(request(url), url(url), AcceptDefaults.CRAWL, heads.conditional(conditions),
                false);
        head.deleteFile();
        return head;
    }

    // the GET of an entry, through a fetcher or through http
    private Fetched get(String url, io.descoped.dc.api.model.api.Fetch through, RequestSender.Conditions conditions) {
        return sender.sendForCrawl(request(url, through), url(url), AcceptDefaults.CRAWL,
                entries.conditional(conditions), false);
    }

    // the robots.txt of each origin of the scope, before anything else is sent
    private void readRobots() {
        RequestSender.Crawling crawling = new RequestSender.Crawling(_ -> null, ROBOTS_REDIRECTS, false, false);
        for (String origin : plan.scope().origins()) {
            RobotsTxt file;
            RuntimeException failure = null;
            try {
                String robotsTxt = origin + "/robots.txt";
                Fetched fetched = sender.sendForCrawl(request(robotsTxt), url(robotsTxt), AcceptDefaults.ROBOTS,
                        crawling, false);
                file = RobotsTxt.answered(fetched.response().statusCode(), new ByteArrayInputStream(fetched.body()));
                if (debug && LOG.isInfoEnabled()) {
                    LOG.info("The robots.txt of {} returned {}", origin, fetched.response().statusCode());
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
            keep(origin, file, failure);
        }
    }

    // the robots.txt of an origin: an unreadable one stops the crawl unless the text bypasses it, a crawl-delay too
    // long stops it, and a crawl-delay is kept for the host
    private void keep(String origin, RobotsTxt file, RuntimeException failure) {
        String host = URI.create(origin).getHost();
        if (file.isUnreachable() && !robots.bypasses(origin)) {
            throw new RunFailedException("The robots.txt of " + host + " cannot be read, so the crawl " + id
                    + " does not start: it treats a robots.txt it cannot read as one that"
                    + " disallows everything", failure);
        }
        Duration delay = file.crawlDelay().orElse(null);
        if (delay != null && delay.compareTo(plan.settings().maxCrawlDelay()) > 0) {
            throw new RunFailedException("The robots.txt of " + host + " requires a crawl-delay of "
                    + delay.toSeconds() + " seconds, longer than " + CrawlSettings.MAX_CRAWL_DELAY + " ("
                    + plan.settings().maxCrawlDelay() + ") allows: the crawl " + id + " does not start");
        }
        if (delay != null) {
            limits.crawlDelay(host, delay);
        }
        robots.add(origin, file);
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
            // the first record of a recrawl or of a crawl with revisit after keeps what the next recrawl compares
            boolean keeps = commit == 1 && (plan.previous() != null || plan.crawl().revisit() != null);
            CommitRecord commitRecord = new CommitRecord(commit, null, appended, List.of(), 0, seeded, reports,
                    seeded && frontier.size() == 0, keeps ? plan.base() : null, keeps ? started : null);
            writer.writeRecord(commitPage(commit, commitRecord));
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
                throw new RunFailedException("A sitemap of " + URI.create(url).getHost() + " cannot be read, so the"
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
            // the answer owns the stream: the seeding closes it with the answer, which deletes the file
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
        if (failure instanceof RunFailedException && message != null
                && (message.startsWith("redirect.") || message.startsWith(RequestSender.LEFT_SCOPE + ":")
                || message.startsWith(RequestSender.DISALLOWED + ":"))) {
            return message.substring(0, message.indexOf(':'));
        }
        return null;
    }

    /**
     * What the fetch of an entry gave, read on the thread that fetched it: its record but for the fates of its links
     * that the frontier decides, the document it stores, the final URL it was redirected to, and its links after the
     * filters that do not need the frontier.
     *
     * @param crawlRecord its record, without links
     * @param body        the document it stores, or {@code null}
     * @param info        the fetch of that document, or {@code null}
     * @param finalUrl    the canonical URL it was redirected to, or {@code null} when it was not
     * @param candidates  its links after the first filters, in its order, or {@code null} when they were not read
     * @param directives  what its page says of {@code noindex} and {@code nofollow}, lifted or not
     * @param unasked     whether no request was sent for it: it rests ({@code revisit after}), or robots.txt disallows it
     */
    record Fetch(CrawlRecord crawlRecord, byte[] body, FetchInfo info, String finalUrl,
                 List<LinkFilter.Candidate> candidates, HtmlLinks.Directives directives, boolean unasked) {

        // a fetch that read no page
        Fetch(CrawlRecord crawlRecord, String finalUrl) {
            this(crawlRecord, null, null, finalUrl, null, HtmlLinks.Directives.NONE, false);
        }

        // whether it failed: no answer, a 5xx or a 429 after the attempts
        boolean failed() {
            return crawlRecord.outcome() == CrawlRecord.Outcome.FAILED;
        }

        // the body is compared by its bytes, and shown only by its length: it is a document of the source
        @Override
        public boolean equals(Object other) {
            return other instanceof Fetch that && Objects.equals(crawlRecord, that.crawlRecord)
                    && Arrays.equals(body, that.body) && Objects.equals(info, that.info)
                    && Objects.equals(finalUrl, that.finalUrl) && Objects.equals(candidates, that.candidates)
                    && Objects.equals(directives, that.directives) && unasked == that.unasked;
        }

        @Override
        public int hashCode() {
            return Objects.hash(crawlRecord, Arrays.hashCode(body), info, finalUrl, candidates, directives, unasked);
        }

        @Override
        public String toString() {
            return "Fetch[crawlRecord=" + crawlRecord + ", body=" + (body == null ? "null" : body.length + " bytes")
                    + ", info=" + info + ", finalUrl=" + finalUrl + ", candidates=" + candidates + ", directives="
                    + directives + ", unasked=" + unasked + "]";
        }
    }

    // fetches an entry and reads what it gave, or takes it as the earlier crawl had it; it writes nothing. An entry that
    // the robots.txt of this run disallows is not asked for, though an earlier run put it in the frontier: it has a
    // record of its own, as a redirect to the same URL is refused, and neither counts as a failure nor ends the count
    private Fetch fetch(CrawlEntry entry) {
        EarlierCrawl.Entry before = earlier == null ? null : earlier.get(entry.position());
        boolean reusable = before != null && reusable(before);
        Fetch fetch;
        if (robots.check(entry.url()) == RobotsRules.Verdict.DISALLOWED) {
            fetch = new Fetch(new CrawlRecord(entry, CrawlRecord.Outcome.DISALLOWED, null, null, null), null, null,
                    null, null, HtmlLinks.Directives.NONE, true);
        } else if (reusable && rests(entry, before)) {
            fetch = unchanged(entry, before, null, before.kept().finalUrl(), null);
        } else {
            fetch = asked(entry, before, reusable ? conditions(entry, before) : null);
        }
        if (debug && LOG.isInfoEnabled()) {
            LOG.info("The crawl {}: {} {}", id, Masking.url(entry.url()), fetch.crawlRecord().outcome().label());
        }
        return fetch;
    }

    // whether the entry can be unchanged without a body: the earlier crawl was of the same values, so its record reads
    // the page as this one would; it lists every link of an HTML page whose links are followed; and where it was
    // redirected to may still be fetched
    private boolean reusable(EarlierCrawl.Entry before) {
        boolean readsLinks = plan.crawl().follow() != null && DocumentKind.HTML.label().equals(before.kind());
        String finalUrl = before.kept().finalUrl();
        return sameValues && (!readsLinks || before.links() != null && before.links().all())
                && (finalUrl == null || entries.hop().apply(finalUrl) == null);
    }

    // whether it rests: its sitemap's lastmod is the one it had, and it was last asked for fewer days than the text's
    // before this crawl started
    private boolean rests(CrawlEntry entry, EarlierCrawl.Entry before) {
        Long days = plan.crawl().revisit();
        return days != null && entry.lastmod() != null && entry.lastmod().equals(before.lastmod())
                && before.requested() != null
                && Duration.between(Instant.parse(before.requested()), Instant.parse(started)).toDays() < days;
    }

    // the conditions to ask with, of the URL whose answer gave them; null when the source gave none that can be sent,
    // the text writes its own, or the page is one the crawl's fetcher renders
    private RequestSender.Conditions conditions(CrawlEntry entry, EarlierCrawl.Entry before) {
        if (plan.crawl().fetch() != null && DocumentKind.HTML.label().equals(before.kind())) {
            return null;
        }
        Map<String, String> headers = new LinkedHashMap<>();
        if (sendable(before.kept().etag())) {
            headers.put("If-None-Match", before.kept().etag());
        }
        if (sendable(before.kept().lastModified())) {
            headers.put("If-Modified-Since", before.kept().lastModified());
        }
        if (headers.isEmpty() || sender.writesConditions()) {
            return null;
        }
        String finalUrl = before.kept().finalUrl();
        String url = finalUrl == null ? entry.url() : finalUrl;
        return new RequestSender.Conditions(url, headers, hop -> url.equals(CanonicalUrl.of(hop)));
    }

    // a header value dc can send: printable ASCII
    private static boolean sendable(String value) {
        return value != null && !value.isEmpty() && value.chars().allMatch(c -> c >= ' ' && c < 127);
    }

    // the canonical URL an answer was redirected to, or null when it was not
    private static String finalUrl(Fetched fetched) {
        // the answer's own URL: the record of the fetch masks what a secret wrote in it
        return fetched.info().redirects() > 0 && fetched.finalUrl() != null
                ? CanonicalUrl.of(fetched.finalUrl()) : null;
    }

    // whether an answer says that what dc asked about has not changed: a 304 from the URL asked with the conditions
    private static boolean notModified(CrawlEntry entry, Fetched fetched, RequestSender.Conditions conditions) {
        if (conditions == null || fetched.response().statusCode() != NOT_MODIFIED) {
            return false;
        }
        String finalUrl = finalUrl(fetched);
        return conditions.url().equals(finalUrl == null ? entry.url() : finalUrl);
    }

    // sends for an entry: a crawl with a fetcher asks first with a HEAD through http, which carries the conditions; a
    // dry run calls no fetcher and has one saved response, which answers the entry itself: it asks no HEAD
    private Fetch asked(CrawlEntry entry, EarlierCrawl.Entry before, RequestSender.Conditions conditions) {
        Fetch fetch;
        try {
            io.descoped.dc.api.model.api.Fetch through = null;
            if (plan.crawl().fetch() != null && !rehearsing) {
                Fetched head = head(entry.url(), conditions);
                if (notModified(entry, head, conditions)) {
                    return unchanged(entry, before, NOT_MODIFIED, finalUrl(head), head.response());
                }
                through = fetcher(head);
            }
            // a fetcher is given no conditions
            RequestSender.Conditions asks = through == null ? conditions : null;
            Fetched fetched = get(entry.url(), through, asks);
            fetch = notModified(entry, fetched, asks)
                    ? unchanged(entry, before, NOT_MODIFIED, finalUrl(fetched), fetched.response())
                    : answered(entry, before, fetched);
        } catch (HostBlockedException e) {
            throw e;
        } catch (ResponseRefusedException e) {
            stillRunning(e);
            fetch = new Fetch(new CrawlRecord(entry, ResponseRefusedException.TOO_LARGE.equals(e.code())
                    ? CrawlRecord.Outcome.TOO_LARGE : CrawlRecord.Outcome.REFUSED, null, null, e.code()), null);
        } catch (RuntimeException e) {
            stillRunning(e);
            fetch = failed(entry, e);
        }
        return fetch;
    }

    // an entry whose request failed: a redirect refused for a reason of its own, or no answer. A run's own failure (a
    // login that failed, a credential not bound to the origin, a fetcher that cannot be opened) is no answer of the
    // site: the site's failures leave the sender as an IllegalStateException after its attempts
    private Fetch failed(CrawlEntry entry, RuntimeException failure) {
        String code = refusal(failure);
        if (code != null) {
            return new Fetch(new CrawlRecord(entry, CrawlRecord.Outcome.REDIRECT, null, null, code), null);
        }
        if (failure instanceof RunFailedException) {
            throw failure;
        }
        if (LOG.isInfoEnabled()) {
            LOG.info("An entry of the crawl {} failed: {} ({})", id, Masking.url(entry.url()),
                    RequestSender.failure(failure));
        }
        return new Fetch(new CrawlRecord(entry, CrawlRecord.Outcome.FAILED, null, null, null), null);
    }

    // an entry the source did not give anew: its document is the earlier one, its links those the earlier record
    // lists, filtered as of now; the directives of a 304's X-Robots-Tag hold, as of any answer. status is null when
    // nothing was asked, and the answer then too
    private Fetch unchanged(CrawlEntry entry, EarlierCrawl.Entry before, Integer status, String finalUrl,
                            Response answer) {
        boolean lifted = robots.overrides(finalUrl == null ? entry.url() : finalUrl);
        HtmlLinks.Directives directives = HtmlLinks.Directives.ofHeaders(answer == null ? List.of()
                : answer.headers().allValues(X_ROBOTS_TAG));
        List<LinkFilter.Candidate> candidates = plan.crawl().follow() == null || before.links() == null ? null
                : links.again(earlier.links(before.links()), directives.nofollow() && !lifted);
        boolean noindex = directives.noindex() && !lifted;
        CrawlRecord.Kept kept = noindex ? null : new CrawlRecord.Kept(before.kept().topic(),
                header(answer, ETAG, before.kept().etag()),
                header(answer, LAST_MODIFIED, before.kept().lastModified()), before.kept().sha256(), finalUrl);
        // asked now, or when it was last asked for: only a crawl with revisit after keeps either
        String requested = null;
        if (!noindex && started != null) {
            requested = status == null ? before.requested() : started;
        }
        CrawlRecord crawlRecord = new CrawlRecord(entry, noindex ? CrawlRecord.Outcome.NOINDEX
                : CrawlRecord.Outcome.UNCHANGED, status, before.kind(), null,
                lifted && (before.overridden() || directives.any()), null, kept, requested);
        return new Fetch(crawlRecord, null, null, finalUrl, candidates, directives, status == null);
    }

    // the values of a header of an answer, comma separated as a manifest has them, or else the one given
    private static String header(Response answer, String name, String otherwise) {
        String values = answer == null ? "" : String.join(",", answer.headers().allValues(name));
        return values.isEmpty() ? otherwise : values;
    }

    private static String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("The JDK has no SHA-256", e);
        }
    }

    // what an answer gave: a document stored, unchanged, not kept or under noindex, with its links; or gone, or refused
    private Fetch answered(CrawlEntry entry, EarlierCrawl.Entry before, Fetched fetched) {
        int status = fetched.response().statusCode();
        String finalUrl = finalUrl(fetched);
        if (status < 200 || status >= 300) {
            return new Fetch(new CrawlRecord(entry, status == 404 || status == 410 ? CrawlRecord.Outcome.GONE
                    : CrawlRecord.Outcome.REFUSED, status, null, null), finalUrl);
        }
        String kind = fetched.info().kind();
        // the page's URL, after its redirects: its links' base, and where the override may lift its directives
        String page = finalUrl == null ? entry.url() : finalUrl;
        boolean lifted = robots.overrides(page);
        HtmlLinks.Directives directives = HtmlLinks.Directives.ofHeaders(fetched.response().headers()
                .allValues(X_ROBOTS_TAG));
        Linked linked = linked(fetched, kind, page, lifted, directives);
        directives = linked.directives();
        List<LinkFilter.Candidate> candidates = linked.candidates();
        boolean overridden = lifted && (directives.any() || linked.nofollow());
        Judged judged = judged(fetched, before, kind, directives, lifted, finalUrl);
        CrawlRecord.Outcome outcome = judged.outcome();
        CrawlRecord.Kept kept = judged.kept();
        boolean stored = outcome == CrawlRecord.Outcome.STORED;
        String requested = stored || outcome == CrawlRecord.Outcome.UNCHANGED ? started : null;
        return new Fetch(new CrawlRecord(entry, outcome, status, kind, null, overridden, null, kept, requested),
                stored ? fetched.body() : null, stored ? fetched.info() : null, finalUrl, candidates, directives,
                false);
    }

    // what an HTML page says of its links: those it gives, filtered, whether any of them is nofollow, and its
    // directives with those its own markup adds; a document of another kind has none
    private record Linked(List<LinkFilter.Candidate> candidates, boolean nofollow, HtmlLinks.Directives directives) {
    }

    private Linked linked(Fetched fetched, String kind, String page, boolean lifted,
                          HtmlLinks.Directives directives) {
        if (!DocumentKind.HTML.label().equals(kind)) {
            return new Linked(null, false, directives);
        }
        FollowLinks follow = plan.crawl().follow();
        boolean whole = follow != null && follow.region() == null;
        HtmlLinks.Page read = HtmlLinks.read(fetched.body(), fetched.info().contentType(), whole);
        HtmlLinks.Directives all = directives.and(read.directives());
        if (follow == null) {
            return new Linked(null, false, all);
        }
        List<HtmlLinks.Link> found = whole ? read.links() : region(fetched);
        return new Linked(links.filter(LinkFilter.base(page, read.base()), found, all.nofollow() && !lifted, lifted),
                found.stream().anyMatch(HtmlLinks.Link::nofollow), all);
    }

    // what is done with a document: its outcome, and what the earlier crawl kept of it when that is what it is
    private record Judged(CrawlRecord.Outcome outcome, CrawlRecord.Kept kept) {
    }

    private Judged judged(Fetched fetched, EarlierCrawl.Entry before, String kind, HtmlLinks.Directives directives,
                          boolean lifted, String finalUrl) {
        boolean keepsKind = plan.crawl().keep().isEmpty() || plan.crawl().keep().contains(kind);
        if (directives.noindex() && !lifted) {
            return new Judged(CrawlRecord.Outcome.NOINDEX, null);
        }
        if (!keepsKind) {
            return new Judged(CrawlRecord.Outcome.NOT_KEPT, null);
        }
        if (before != null && before.kept().sha256().equals(sha256(fetched.body()))) {
            // the bytes the earlier crawl stored: not stored again
            return new Judged(CrawlRecord.Outcome.UNCHANGED, new CrawlRecord.Kept(before.kept().topic(),
                    header(fetched.response(), ETAG, null), header(fetched.response(), LAST_MODIFIED, null),
                    before.kept().sha256(), finalUrl));
        }
        return new Judged(CrawlRecord.Outcome.STORED, null);
    }

    // the links in the regions of a page that the query of its region matches, region by region, in order
    private List<HtmlLinks.Link> region(Fetched fetched) {
        List<HtmlLinks.Link> found = new ArrayList<>();
        for (Doc region : queries.items(plan.crawl().follow().region(), fetched.document(), Map.of())) {
            found.addAll(HtmlLinks.links(region.bytes()));
        }
        return found;
    }

    // the fates of an entry's links that the frontier decides, in the page's order, its links that pass taken by the
    // frontier to be appended at the commit; the final URL of a redirect is seen first, and told when it is new
    private CrawlRecord decided(Fetch fetch, List<String> seen) {
        if (fetch.finalUrl() != null && frontier.see(fetch.finalUrl())) {
            seen.add(CrawlEntry.position(fetch.finalUrl()));
        }
        if (fetch.candidates() == null) {
            return fetch.crawlRecord();
        }
        CrawlEntry entry = fetch.crawlRecord().entry();
        String from = entry.position();
        int depth = entry.depth() + 1;
        int appended = 0;
        Links.Listing listing = new Links.Listing();
        for (LinkFilter.Candidate candidate : fetch.candidates()) {
            Links.Fate fate = candidate.fate();
            if (fate == null) {
                if (frontier.hasSeen(candidate.url())) {
                    fate = Links.Fate.SEEN;
                } else if (depth > plan.crawl().follow().depth()) {
                    fate = Links.Fate.TOO_DEEP;
                } else if (appended >= MOST_NEW) {
                    fate = Links.Fate.CUT;
                } else {
                    fate = switch (frontier.link(new CrawlEntry(candidate.url(), CrawlEntry.Found.LINK, depth, null,
                            candidate.overridden(), from))) {
                        case APPENDED -> Links.Fate.FOLLOWED;
                        case SEEN -> Links.Fate.SEEN;
                        case FULL -> Links.Fate.CUT;
                    };
                }
                if (fate == Links.Fate.FOLLOWED) {
                    appended++;
                }
            }
            listing.add(candidate.url(), fate);
        }
        return fetch.crawlRecord().withLinks(listing.links());
    }

    // a batch of F, cut: its slots, how many of them the writer released, and the slot of its commit record when the
    // batch after it is cut before it commits
    private final class Batch implements Slot.Owner {
        private final int start;
        private final int end;
        private List<Slot> slots;
        private RecordSlot commitSlot;
        private int released;

        Batch(int start, int end) {
            this.start = start;
            this.end = end;
        }

        // told on the thread of the crawl, which alone marks slots done and writes the records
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
        private final Map<Integer, Fetch> done = new HashMap<>();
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
        // the crawl's thread alone: the positions the batch being released saw and did not append
        private final List<String> seen = new ArrayList<>();

        // failing: the failed entries in a row that the last batch committed ends with, which a resumed run goes on
        // counting
        Batches(TaskGroup group, int start, int failing) {
            this.group = group;
            this.next = start;
            this.released = start;
            this.cutEnd = start;
            this.failedInARow = failing;
        }

        void run() throws InterruptedException {
            while (true) {
                startEntries();
                if (released == next && (limited || cut.isEmpty() && cutEnd >= frontier.size())) {
                    // every entry started is released: F is exhausted, or the limit ended the starts
                    return;
                }
                for (Fetch fetch : await()) {
                    release(fetch);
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
                committed.committedInFirstBatch(positions);
                first = false;
            }
            if (!cut.isEmpty()) {
                // the entries of the batch wait behind the commit record of the batch before it
                cut.peekLast().commitSlot = writer.reserveRecord();
            }
            Batch batch = new Batch(cutEnd, end);
            batch.slots = writer.expect(positions, batch);
            cut.add(batch);
            cutEnd = end;
            events.pageStarted(id);
            events.positionsExpected(id, end - batch.start);
            return true;
        }

        private void start(int index) {
            CrawlEntry entry = frontier.get(index);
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
                    ended(index, fetch(entry), null);
                } catch (RuntimeException | Error e) {
                    ended(index, null, e);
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
        private void ended(int index, Fetch fetch, Throwable thrown) {
            lock.lock();
            try {
                running--;
                if (thrown != null) {
                    if (failure == null) {
                        failure = thrown;
                    }
                } else {
                    done.put(index, fetch);
                }
                changed.signalAll();
            } finally {
                lock.unlock();
            }
        }

        // waits until the next entry to release is done, a place is free for an entry that may start, or an entry
        // failed the run; gives the entries done from the next to release on, in F's order
        private List<Fetch> await() throws InterruptedException {
            boolean startable = !limited && next < released + 2 * threads
                    && (next < cutEnd || Frontier.cut(cutEnd, frontier.size(), cut.isEmpty()) >= 0);
            List<Fetch> inOrder = new ArrayList<>();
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

        // releases the next entry, in F's order: the fates of its links that the frontier decides, then its record
        // and its document; and commits each batch whose entries are all released. The entry that is the last of too
        // many failed ones in a row fails the run first
        private void release(Fetch fetch) {
            // an entry nothing was asked for says nothing of the site: it neither adds to the count nor ends it
            if (fetch.failed()) {
                failedInARow++;
            } else if (!fetch.unasked()) {
                failedInARow = 0;
            }
            if (failedInARow >= plan.settings().failuresInARow()) {
                throw new RunFailedException("The crawl " + id + " had " + failedInARow + " consecutive entries that"
                        + " failed (" + CrawlSettings.FAILURES_IN_A_ROW + "): the site does not respond, and the run"
                        + " ends at the last of them");
            }
            Slot slot = slot(released);
            CrawlRecord crawlRecord = decided(fetch, seen);
            writer.storeRecord(slot, RECORD, crawlRecord.json());
            if (fetch.body() != null) {
                writer.document(slot, DOCUMENT, fetch.body(), fetch.info());
            }
            writer.done(slot);
            released++;
            while (!cut.isEmpty() && cut.peekFirst().isReleased()) {
                commitBatch(cut.pollFirst());
            }
        }

        // the commit of a batch: the links of its pages appended, its record, then the entries of the batch after it
        // follow
        private void commitBatch(Batch batch) {
            commit++;
            List<CrawlEntry> appended = frontier.appendLinks();
            boolean ended = batch.end == frontier.size();
            CommitRecord commitRecord = new CommitRecord(commit, new int[]{batch.start, batch.end}, appended, seen,
                    failedInARow, null, List.of(), ended);
            seen.clear();
            if (batch.commitSlot == null) {
                writer.writeRecord(commitPage(commit, commitRecord));
            } else {
                writer.write(batch.commitSlot, commitPage(commit, commitRecord));
            }
            events.pageStepsDone(id);
            events.pageComplete(id);
            frontier.forget(batch.end);
            if (batch.commitSlot != null) {
                writer.done(batch.commitSlot);
            }
        }
    }
}
