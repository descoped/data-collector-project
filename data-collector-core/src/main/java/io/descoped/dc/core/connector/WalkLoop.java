package io.descoped.dc.core.connector;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.connector.Answer;
import io.descoped.dc.api.connector.Ask;
import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.api.connector.Download;
import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.StreamSlot;
import io.descoped.dc.api.connector.Walk;
import io.descoped.dc.api.connector.WalkContext;
import io.descoped.dc.api.connector.WalkFailedException;
import io.descoped.dc.api.connector.WalkState;
import io.descoped.dc.api.connector.WalkTasks;
import io.descoped.dc.api.content.ContentStoreLimits;
import io.descoped.dc.api.content.StoredMessage;
import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Template;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Accept;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.StatusRange;
import io.descoped.dc.api.model.connector.Connector;
import io.descoped.dc.core.engine.EntryLimit;
import io.descoped.dc.core.engine.Fetched;
import io.descoped.dc.core.engine.MarkValues;
import io.descoped.dc.core.engine.PageRecord;
import io.descoped.dc.core.engine.PageTopic;
import io.descoped.dc.core.engine.Places;
import io.descoped.dc.core.engine.PlugInFailure;
import io.descoped.dc.core.engine.RecordPosition;
import io.descoped.dc.core.engine.RequestBodies;
import io.descoped.dc.core.engine.RequestSender;
import io.descoped.dc.core.engine.RunControl;
import io.descoped.dc.core.engine.Slot;
import io.descoped.dc.core.engine.StartRun;
import io.descoped.dc.core.engine.StreamWriter;
import io.descoped.dc.core.engine.TaskGroup;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.util.ConfigurationMap;
import io.descoped.dc.core.value.Values;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The run of a connector, the start of its specification: the connector's walk ({@link Walk}), given what it asks of
 * dc ({@link WalkContext}), and the records of its walk in {@code <topic>-pages}. dc sends every request the walk
 * asks for, writes every entry in the order the walk asked for its places, and keeps the walk's state by part.
 * <p>
 * <b>The records</b> are of the walk's key, the hash of {@code walk} and the connector's id, in layout
 * {@value RecordPosition#LAYOUT}:
 * <table>
 * <caption>The records of a walk</caption>
 * <tr><th>Kind</th><th>When</th><th>Its content</th></tr>
 * <tr><td>{@code pass}</td><td>before the first entry of a new pass</td><td>its mark only: the pass's number, and
 * {@code start} or {@code end} (after a pass that ended)</td></tr>
 * <tr><td>{@code walk}</td><td>at each commit, after the batch's entries</td><td>{@code walk}: the parts the batch
 * changed (a removed part is {@code null}) and the hashes of the batch's positions; its mark names the parts the
 * source started over in the batch, with their codes ({@code restarts})</td></tr>
 * <tr><td>{@code checkpoint}</td><td>after {@code data.collector.walk.checkpoint-records} walk records, or when the
 * commits since the last wrote as much state as the whole, and at the end of each pass</td><td>{@code checkpoint}:
 * every part, over as many records as {@code data.collector.walk.checkpoint-bytes} needs</td></tr>
 * <tr><td>{@code end}</td><td>after the last entry of a pass</td><td>its mark only</td></tr>
 * </table>
 * Every record falls between two batches, so the entries after the last record are the batch that was not committed.
 * The summary of the walk's key, in every record's state, holds the pass, whether it ended, the page topic's last
 * record before the pass ({@code passAfter}) and, once there is one, where the latest checkpoint starts
 * ({@link PageTopic}). A run reads the records from the latest checkpoint to the last record, and no others, to have
 * every part; a run whose pass ended starts the next pass with those parts.
 * <p>
 * <b>Each position once in a pass.</b> A position the walk asks for again in the pass is a place that stores
 * nothing: dc writes the first place of a position in a pass and no other, whether the source gives the position twice,
 * in one batch or in two, or lists a part again from its start ({@link WalkContext#restarted}). A run that goes on with
 * a pass an earlier run did not end reads back every position the pass wrote: the hashes of the pass's walk records,
 * and the positions the topic holds after the last record, the batch that was not committed.
 * <p>
 * The walk runs on the run's thread; what it forks runs on virtual threads of a group of its own, each holding one of
 * the run's places ({@code data.collector.worker.threads}). A stop cancels all of it, and nothing is written after.
 */
public final class WalkLoop implements StartRun {

    private static final Logger LOG = LoggerFactory.getLogger(WalkLoop.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String THE_CONNECTOR = "The connector ";
    private static final String KIND = "walk";
    private static final String PARTS = "parts";
    private static final String RELEASED = "released";
    private static final String CONTENT = "walk";
    private static final String CHECKPOINT = "checkpoint";
    private static final String PASS = "pass";
    private static final String ENDED = "ended";
    private static final String PASS_AFTER = "passAfter";
    private static final String URL_VARIABLE = "url";
    private static final Template URL = new Template("${" + URL_VARIABLE + "}");
    // the bytes a message of the store needs beside a document: its position, its manifest
    private static final long MESSAGE_MARGIN = 64L * 1024;
    private static final long MIB = 1024L * 1024;
    // a connector's answers: every one but those dc handles; a 401 is dc's when the ask has a login
    private static final List<Accept> ANSWERS = List.of(new Accept(List.of(new StatusRange(200, 299),
            new StatusRange(304, 304), new StatusRange(400, 400), new StatusRange(402, 428),
            new StatusRange(430, 499)), null));
    private static final List<Accept> ANSWERS_WITHOUT_LOGIN = List.of(new Accept(List.of(new StatusRange(200, 299),
            new StatusRange(304, 304), new StatusRange(400, 428), new StatusRange(430, 499)), null));
    // bound on a task of the walk, which holds a place
    private static final ScopedValue<Boolean> IN_TASK = ScopedValue.newInstance();

    private final Connector connector;
    private final ConnectorProvider provider;
    private final Set<String> codes;
    private final StreamWriter writer;
    private final TopicState state;
    private final EntryLimit limit;
    private final RunControl control;
    private final Places places;
    private final Values values;
    private final Map<String, Object> parameters;
    private final ConfigurationMap configuration;
    private final Masking masking;
    private final long maxBodyBytes;
    private final int maxPositionBytes;
    private final WalkSettings settings;
    private final String key;
    private final Set<Value> written = Collections.newSetFromMap(new IdentityHashMap<>());
    // the logins the block names, the only ones an ask may name
    private final Set<String> logins;

    private RequestSender sender;
    private Thread walker;
    private long pass;
    private boolean resumed;
    private String passAfter;
    // the parts, sorted, read on any thread, changed on the walk's
    private final ConcurrentSkipListMap<String, String> parts = new ConcurrentSkipListMap<>();
    private long stateBytes;
    // the batch: the positions asked for since the last commit
    private final List<String> batch = new ArrayList<>();
    // the hashes of the positions this run asked for in the pass, and of those earlier runs wrote in it
    private final Set<String> asked = new HashSet<>();
    private final Set<String> writtenBefore = new HashSet<>();
    // the parts the source started over since the last commit, which its walk record names
    private ArrayNode restarts = JsonNodeFactory.instance.arrayNode();
    private int recordsSinceCheckpoint;
    private long bytesSinceCheckpoint;
    private final AtomicLong expected = new AtomicLong();
    private final AtomicLong finished = new AtomicLong();
    // the texts fill gave from a value that reads a setting or makes a call, which a request shows masked
    private final Set<String> hiddenTexts = ConcurrentHashMap.newKeySet();
    // the first refusal of the walk, or the limit reached: it refuses every call after it, and ends the run
    private final AtomicReference<RuntimeException> stop = new AtomicReference<>();
    // what dc threw to the walk that is not of its own classes: a failure of a request, a refused call. Weakly held,
    // so a failure the connector caught and dropped is not kept for the rest of a long walk
    private final Set<Throwable> madeHere = Collections.synchronizedSet(Collections.newSetFromMap(
            new WeakHashMap<>()));
    // the groups of work the walk made and did not close yet, and how many it left open
    private final Set<Tasks> openGroups = ConcurrentHashMap.newKeySet();
    private final AtomicLong groupsMade = new AtomicLong();
    private final AtomicInteger groupsLeftOpen = new AtomicInteger();

    // the task's entry limit was reached: the walk ends there, and the pass does not
    private static final class LimitReached extends RuntimeException {
        @java.io.Serial
        private static final long serialVersionUID = 1L;

        LimitReached() {
            super("The task's limit of entries is reached", null, false, false);
        }
    }

    /**
     * A connector's run.
     *
     * @param connector     the connector's function
     * @param provider      its provider
     * @param codes         the codes its words declare
     * @param writer        the writer of the stream
     * @param state         what an earlier run of the topic left
     * @param limit         the task's entry limit
     * @param control       whether the run was stopped
     * @param places        the run's places ({@code data.collector.worker.threads})
     * @param values        what fills a value of the connector's block
     * @param parameters    the values of the specification's parameters
     * @param configuration the configuration, whose keys under {@code data.collector.connector.<name>.} the connector
     *                      is given
     * @param masking       what tells a header the configuration masks
     * @param maxBodyBytes  the most of a body dc holds
     * @param limits        the store's limits
     */
    public WalkLoop(Connector connector, ConnectorProvider provider, Set<String> codes, StreamWriter writer,
                    TopicState state, EntryLimit limit, RunControl control, int places, Values values,
                    Map<String, Object> parameters, ConfigurationMap configuration, Masking masking, long maxBodyBytes,
                    ContentStoreLimits limits) {
        this.connector = connector;
        this.provider = provider;
        this.codes = Set.copyOf(codes);
        this.writer = writer;
        this.state = state;
        this.limit = limit;
        this.control = control;
        this.places = new Places(places);
        this.values = values;
        this.parameters = parameters;
        this.configuration = configuration;
        this.masking = masking;
        this.maxBodyBytes = Math.clamp(maxBodyBytes, 0, Math.max(0, limits.maxPublishBytes() - MESSAGE_MARGIN));
        this.maxPositionBytes = limits.maxPositionBytes();
        this.settings = WalkSettings.of(configuration);
        this.key = MarkValues.key(KIND, connector.id());
        ConnectorValues.of(connector).forEach(value -> written.add(value.value()));
        this.logins = Set.copyOf(connector.logins());
    }

    @Override
    public boolean isOf(Function function) {
        return connector == function;
    }

    /**
     * Runs the walk to the end of its pass, then writes a checkpoint and the end of the pass; it reads no page.
     *
     * @param sender what sends the walk's requests
     * @return {@code null}
     * @throws InterruptedException when the thread is interrupted while it waits
     */
    @Override
    public Fetched run(RequestSender sender) throws InterruptedException {
        this.sender = sender;
        this.walker = Thread.currentThread();
        begin();
        limit.itemsStep();
        Walk walk;
        try {
            walk = provider.walk(connector);
        } catch (RuntimeException e) {
            throw new IllegalStateException("The connector provider '" + connector.feature() + "' failed to create"
                    + " the walk of " + connector.id() + " with " + e.getClass().getName(), e);
        }
        RuntimeException failure = walk(walk);
        // a refusal or the limit stops the walk even when the walk caught it and went on
        RuntimeException stopped = stop.get();
        if (stopped != null) {
            if (failure != null && failure != stopped) {
                stopped.addSuppressed(told(failure));
            }
            failure = stopped;
        }
        if (failure instanceof LimitReached) {
            LOG.info("The walk of {} reached the task's limit of entries: its pass resumes in the next run",
                    connector.id());
            return null;
        }
        if (failure instanceof WalkFailedException && LOG.isWarnEnabled()) {
            LOG.warn("The walk of {} failed: {}", connector.id(), failure(failure));
        }
        if (failure != null) {
            throw told(failure);
        }
        if (groupsLeftOpen.get() > 0) {
            throw ConnectorRefusedException.of(ConnectorCodes.OPEN_GROUP, "The walk of " + connector.id()
                    + " left " + groupsLeftOpen.get() + " groups of work open: dc closed them, which cancelled what"
                    + " they still ran");
        }
        if (finished.get() < expected.get()) {
            throw ConnectorRefusedException.of(ConnectorCodes.OPEN_SLOT, "The walk of " + connector.id()
                    + " ended with " + (expected.get() - finished.get()) + " stream slots not done");
        }
        if (!batch.isEmpty()) {
            // the places asked for after the walk's last commit go in a walk record of their own, so a run that goes
            // on in the pass after a stop before its end writes none of them again
            new Context().commitBatch(PartChanges.none());
        }
        checkpoint();
        writer.writeRecord(new PageRecord(RecordPosition.END, key, fields(), summary(RecordPosition.END, true), null,
                null, null));
        return null;
    }

    // runs the walk; the groups of work it left open on its thread are closed after it, which cancels what they run
    private RuntimeException walk(Walk walk) throws InterruptedException {
        try {
            walk.run(new Context());
            return null;
        } catch (RuntimeException e) {
            return e;
        } finally {
            closeLeftOpen();
        }
    }

    // closes the groups of work the calling thread made and left open, the latest first
    private void closeLeftOpen() {
        Thread owner = Thread.currentThread();
        List<Tasks> left = openGroups.stream().filter(group -> group.owner == owner)
                .sorted(Comparator.comparingLong((Tasks group) -> group.made).reversed()).toList();
        for (Tasks group : left) {
            groupsLeftOpen.incrementAndGet();
            group.close();
        }
    }

    // the stop of the walk: the first refusal, or the limit; every call of the walk after it throws it again
    private RuntimeException stopWith(RuntimeException refusal) {
        stop.compareAndSet(null, refusal);
        return refusal;
    }

    private void requireNotStopped() {
        RuntimeException stopped = stop.get();
        if (stopped != null) {
            throw stopped;
        }
    }

    // a failure dc made, which is told as it is, though its class is the JDK's
    private <E extends RuntimeException> E madeByDc(E failure) {
        madeHere.add(failure);
        return failure;
    }

    // the failure of the walk as the run ends with it: what the connector threw is told by its class and its reason,
    // never by its message or its causes, which may hold a part of the source's document; what dc threw to it goes on
    private RuntimeException told(RuntimeException failure) {
        boolean plugIn = failure instanceof WalkFailedException
                || !PlugInFailure.dcs(failure) && !madeHere.contains(failure);
        return plugIn ? PlugInFailure.of("The walk of " + connector.id(), failure(failure)) : failure;
    }

    // what a log may say of a walk's failure: the class of each cause, and the connector's reason
    private static String failure(Throwable failure) {
        StringBuilder text = new StringBuilder();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && seen.add(cause) && seen.size() <= 8;
             cause = cause.getCause()) {
            if (!text.isEmpty()) {
                text.append(" <- ");
            }
            text.append(cause.getClass().getName());
            if (cause instanceof WalkFailedException walkFailed && walkFailed.reason() != null) {
                text.append(": ").append(walkFailed.reason().replaceAll("\\p{Cntrl}", " ").strip());
            }
        }
        return text.toString();
    }

    // what the earlier runs left: the parts, the pass, and the batch not committed; a new pass writes its record
    private void begin() throws InterruptedException {
        RecordPosition last = state.lastRecord();
        if (last == null) {
            pass = 1;
            startPass("start");
            return;
        }
        ObjectNode summary = state.summary(key);
        if (!key.equals(last.key()) || summary == null || !KIND.equals(summary.path("kind").asText())) {
            throw new RunFailedException("The topic contains another walk than that of " + connector.id()
                    + ", or another mode: give the run a new topic");
        }
        replay(summary);
        long before = summary.path(PASS).asLong();
        if (summary.path(ENDED).asBoolean()) {
            pass = before + 1;
            UUID lastId = state.lastRecordId();
            passAfter = lastId == null ? null : lastId.toString();
            startPass(RecordPosition.END);
            return;
        }
        pass = before;
        resumed = true;
        passAfter = summary.path(PASS_AFTER).isTextual() ? summary.get(PASS_AFTER).asText() : null;
        // what the pass wrote: the positions of its walk records, and the batch not committed, which the topic holds
        // after the last record
        writtenBefore.addAll(releasedInPass());
        ObjectNode lastMark = state.lastMark();
        writtenBefore.addAll(state.writtenSince(lastMark == null ? null : lastMark.get("streamAt")));
    }

    // the hashes of the positions of the walk records of the pass, after the record before it
    private Set<String> releasedInPass() throws InterruptedException {
        Set<String> hashes = new HashSet<>();
        UUID after = passAfter == null ? null : UUID.fromString(passAfter);
        writer.held(() -> {
            UUID to = writer.lastRecordId();
            if (to != null && !to.equals(after)) {
                writer.readPages(after, to, message -> {
                    RecordPosition at = RecordPosition.parse(message.position());
                    if (at != null && key.equals(at.key()) && RecordPosition.WALK.equals(at.kind())) {
                        content(message, CONTENT).path(RELEASED).forEach(hash -> hashes.add(hash.asText()));
                    }
                });
            }
            return null;
        });
        return hashes;
    }

    private void startPass(String from) {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        fields.put("connector", connector.id());
        fields.put("feature", connector.feature());
        fields.put(PASS, pass);
        fields.put("from", from);
        writer.writeRecord(new PageRecord(RecordPosition.PASS, key, fields, summary(RecordPosition.PASS, false), null,
                null, null));
    }

    // the parts from the latest checkpoint and the walk records after it, to the last record
    private void replay(ObjectNode summary) throws InterruptedException {
        JsonNode checkpoint = summary.get(PageTopic.CHECKPOINT);
        UUID after = checkpoint != null && checkpoint.path(PageTopic.AFTER).isTextual()
                ? UUID.fromString(checkpoint.get(PageTopic.AFTER).asText()) : null;
        UUID to = state.lastRecordId();
        if (to == null) {
            return;
        }
        writer.readPages(after, to, message -> {
            RecordPosition at = RecordPosition.parse(message.position());
            if (at == null || !key.equals(at.key())) {
                throw new RunFailedException("The page topic contains a record of another walk than that of "
                        + connector.id() + ": give the run a new topic");
            }
            if (RecordPosition.CHECKPOINT.equals(at.kind())) {
                content(message, CHECKPOINT).path(PARTS).properties()
                        .forEach(part -> put(part.getKey(), part.getValue().toString()));
            } else if (RecordPosition.WALK.equals(at.kind())) {
                content(message, CONTENT).path(PARTS).properties().forEach(part -> {
                    if (part.getValue().isNull()) {
                        remove(part.getKey());
                    } else {
                        put(part.getKey(), part.getValue().toString());
                    }
                });
            }
        });
    }

    private static JsonNode content(StoredMessage message, String contentKey) {
        byte[] content = message.content(contentKey);
        if (content == null) {
            throw new IllegalStateException("A record of a walk has no " + contentKey);
        }
        try {
            return JSON.readTree(content);
        } catch (IOException e) {
            throw new IllegalStateException("A record of a walk is not JSON", e);
        }
    }

    private void put(String part, String partState) {
        String before = parts.put(part, partState);
        stateBytes += before == null ? (long) part.length() + partState.length()
                : (long) partState.length() - before.length();
    }

    private void remove(String part) {
        String before = parts.remove(part);
        if (before != null) {
            stateBytes -= (long) before.length() + part.length();
        }
    }

    private ObjectNode fields() {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        fields.put(PASS, pass);
        return fields;
    }

    private ObjectNode summary(String at, boolean ended) {
        ObjectNode summary = JsonNodeFactory.instance.objectNode();
        summary.put("kind", KIND);
        summary.put("at", at);
        summary.put(PASS, pass);
        summary.put(ENDED, ended);
        summary.put(PASS_AFTER, passAfter);
        return summary;
    }

    // every part, in records of at most the bytes the settings say
    private void checkpoint() {
        List<ObjectNode> chunks = new ArrayList<>();
        ObjectNode chunk = JsonNodeFactory.instance.objectNode();
        long size = 0;
        for (Map.Entry<String, String> part : parts.entrySet()) {
            long partSize = (long) part.getKey().length() + part.getValue().length();
            if (size > 0 && size + partSize > settings.checkpointBytes()) {
                chunks.add(chunk);
                chunk = JsonNodeFactory.instance.objectNode();
                size = 0;
            }
            chunk.set(part.getKey(), json(part.getValue()));
            size += partSize;
        }
        chunks.add(chunk);
        for (int i = 0; i < chunks.size(); i++) {
            PageRecord.Checkpoint where = placeOf(i, chunks.size());
            ObjectNode fields = fields();
            fields.put("record", i + 1);
            fields.put("records", chunks.size());
            ObjectNode content = JsonNodeFactory.instance.objectNode();
            content.set(PARTS, chunks.get(i));
            writer.writeRecord(new PageRecord(RecordPosition.CHECKPOINT, key, fields,
                    summary(RecordPosition.CHECKPOINT, false), CHECKPOINT, bytes(content), null, where));
        }
        recordsSinceCheckpoint = 0;
        bytesSinceCheckpoint = 0;
    }

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (IOException e) {
            throw new IllegalStateException("A part of a walk's state is not JSON", e);
        }
    }

    private static byte[] bytes(JsonNode node) {
        try {
            return JSON.writeValueAsBytes(node);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("A record of a walk is plain JSON", e);
        }
    }

    // where the record of a checkpoint with so many records stands in it
    private static PageRecord.Checkpoint placeOf(int index, int count) {
        if (count == 1) {
            return PageRecord.Checkpoint.WHOLE;
        }
        if (index == 0) {
            return PageRecord.Checkpoint.OPENS;
        }
        return index == count - 1 ? PageRecord.Checkpoint.CLOSES : PageRecord.Checkpoint.WITHIN;
    }

    // what the walk asks of dc, and the state it reads
    private final class Context implements WalkContext, WalkState {

        private void onWalker(String what) {
            if (Thread.currentThread() != walker) {
                throw ConnectorRefusedException.of(ConnectorCodes.THREAD, THE_CONNECTOR + connector.id() + " "
                        + what + " on another thread than the one that runs its walk");
            }
        }

        @Override
        public String fill(Value value) {
            if (value == null) {
                return null;
            }
            if (!written.contains(value)) {
                throw madeByDc(new IllegalArgumentException(THE_CONNECTOR + connector.id() + " fills a value that is not"
                        + " one of its block"));
            }
            String text = values.fillPublic(value, parameters, "the block of " + connector.id());
            if (text != null && !text.isEmpty() && hides(value)) {
                hiddenTexts.add(text);
            }
            return text;
        }

        // whether a value reads a setting, makes a call or reads a name the run masks: what it gives is masked
        private boolean hides(Value value) {
            return Values.readsSetting(value) || !Values.calls(value).isEmpty()
                    || Values.names(value).stream().anyMatch(masking::isSecret);
        }

        @Override
        public Answer send(Ask ask) throws InterruptedException {
            requireNotStopped();
            return new WalkAnswer(fetch(ask, false));
        }

        @Override
        public Download download(Ask ask) throws InterruptedException {
            requireNotStopped();
            return new FileDownload(fetch(ask, true));
        }

        private Fetched fetch(Ask ask, boolean toFile) throws InterruptedException {
            control.check();
            // the block's login, or another the block names, which the ask names by the name the text wrote
            String login = ask.login() == null ? connector.login() : ask.login();
            if (ask.login() != null && !logins.contains(ask.login())) {
                throw stopWith(ConnectorRefusedException.of(ConnectorCodes.LOGIN, THE_CONNECTOR + connector.id()
                        + " sends a request with a login its block does not name"));
            }
            if (!sender.connectorMayGo(login, ask.url())) {
                throw stopWith(ConnectorRefusedException.of(ConnectorCodes.ORIGIN, THE_CONNECTOR + connector.id()
                        + " requests a URL its login may not go to: with the block's login, a path after the source's"
                        + " URL, the source's origin or one the login lists; with another login of the block, only"
                        + " one that login lists"));
            }
            Map<String, Object> variables = new LinkedHashMap<>();
            Set<String> hidden = new HashSet<>();
            Template url = url(ask.url(), variables, hidden);
            Map<String, List<Value>> headers = new LinkedHashMap<>();
            Set<String> hiddenHeaders = new HashSet<>();
            int n = 0;
            for (Map.Entry<String, List<String>> header : ask.headers().entrySet()) {
                requireHeader(header.getKey());
                for (String value : header.getValue()) {
                    String name = "h" + n++;
                    variables.put(name, value);
                    if (hiddenIn(value)) {
                        hidden.add(name);
                        hiddenHeaders.add(header.getKey());
                    }
                    headers.computeIfAbsent(header.getKey(), _ -> new ArrayList<>())
                            .add(new Template("${" + name + "}"));
                }
            }
            boolean post = Ask.POST.equals(ask.method());
            Request request = new Request(connector.id(), List.of(), post ? Method.POST : Method.GET, url,
                    login, null, null, headers, null, null, login == null ? ANSWERS_WITHOUT_LOGIN : ANSWERS,
                    List.of());
            Fetched fetched;
            try {
                fetched = sender.sendForConnector(request, variables, hidden, hiddenHeaders,
                        Ask.HEAD.equals(ask.method()), post ? RequestBodies.raw(ask.body(), ask.contentType()) : null,
                        toFile);
            } catch (RuntimeException e) {
                // dc's own failure of the request, whatever its class: its message is dc's, made masked
                throw madeByDc(e);
            }
            if (Thread.interrupted()) {
                fetched.deleteFile();
                throw new InterruptedException();
            }
            return fetched;
        }

        // a header an ask may send, or the walk stops with the refusal
        private void requireHeader(String name) {
            try {
                ConnectorRefusedException.requireHeader(connector.id(), name, masking.isSecret(name));
            } catch (ConnectorRefusedException e) {
                throw stopWith(e);
            }
        }

        // whether a text holds what a setting or a call gave
        private boolean hiddenIn(String text) {
            for (String hiddenText : hiddenTexts) {
                if (text.contains(hiddenText)) {
                    return true;
                }
            }
            return false;
        }

        // the text a setting or a call gave that a URL holds first from a place, the longest of those that start at one
        // place; null when it holds none
        private String firstHidden(String url, int from) {
            int at = -1;
            String found = null;
            for (String hiddenText : hiddenTexts) {
                int index = url.indexOf(hiddenText, from);
                if (index >= 0 && (found == null || index < at
                        || index == at && hiddenText.length() > found.length())) {
                    at = index;
                    found = hiddenText;
                }
            }
            return found;
        }

        // the URL of an ask as names it fills: the URL whole, or, when it holds what a setting or a call gave, its
        // pieces, each such text a piece of its own, which a log shows masked
        private Template url(String url, Map<String, Object> variables, Set<String> hidden) {
            List<String> pieces = new ArrayList<>();
            List<Boolean> hides = new ArrayList<>();
            int from = 0;
            while (from < url.length()) {
                String found = firstHidden(url, from);
                if (found == null) {
                    break;
                }
                int at = url.indexOf(found, from);
                if (at > from) {
                    pieces.add(url.substring(from, at));
                    hides.add(false);
                }
                pieces.add(found);
                hides.add(true);
                from = at + found.length();
            }
            if (pieces.isEmpty()) {
                variables.put(URL_VARIABLE, url);
                return URL;
            }
            if (from < url.length()) {
                pieces.add(url.substring(from));
                hides.add(false);
            }
            StringBuilder template = new StringBuilder();
            for (int i = 0; i < pieces.size(); i++) {
                String name = URL_VARIABLE + i;
                variables.put(name, pieces.get(i));
                boolean hide = hides.get(i);
                if (hide) {
                    hidden.add(name);
                }
                template.append("${").append(name).append('}');
            }
            return new Template(template.toString());
        }

        @Override
        public StreamSlot expect(String position) {
            requireNotStopped();
            try {
                return expectAt(position);
            } catch (ConnectorRefusedException | LimitReached e) {
                throw stopWith(e);
            }
        }

        private StreamSlot expectAt(String position) {
            onWalker("requests a stream slot");
            control.check();
            ConnectorRefusedException.requirePosition(connector.id(), position, maxPositionBytes);
            String hash = TopicState.hash(position);
            if (asked.contains(hash)) {
                // asked for before in the pass: its first place is the one written, and this one is no entry
                return new Repeated(position);
            }
            if (batch.size() >= ConnectorRefusedException.MOST_IN_BATCH) {
                throw ConnectorRefusedException.of(ConnectorCodes.BATCH, THE_CONNECTOR + connector.id()
                        + " requests more than " + ConnectorRefusedException.MOST_IN_BATCH + " slots in a batch:"
                        + " it commits too seldom");
            }
            // a place an earlier run of the pass wrote is asked for again and not written: no entry of the limit
            if (writtenBefore.remove(hash)) {
                state.commit(List.of(position));
            } else {
                if (limit.isReached()) {
                    throw stopWith(new LimitReached());
                }
                limit.itemStarted();
            }
            asked.add(hash);
            batch.add(position);
            Slot slot = writer.expect(List.of(position), null).getFirst();
            expected.incrementAndGet();
            return new Place(slot);
        }

        @Override
        public void commit(PartChanges changes) {
            requireNotStopped();
            try {
                commitBatch(changes);
            } catch (ConnectorRefusedException e) {
                throw stopWith(e);
            }
        }

        private void commitBatch(PartChanges changes) {
            onWalker("commits");
            control.check();
            ObjectNode changed = JsonNodeFactory.instance.objectNode();
            long size = 0;
            Map<String, String> normal = new LinkedHashMap<>();
            for (Map.Entry<String, String> put : changes.puts().entrySet()) {
                ConnectorRefusedException.requirePart(connector.id(), put.getKey());
                size += ConnectorRefusedException.requireStateSize(connector.id(), put.getKey(), put.getValue())
                        + put.getKey().length();
                JsonNode node;
                try {
                    node = JSON.readTree(put.getValue());
                } catch (IOException _) {
                    node = null;
                }
                if (node == null || node.isMissingNode()) {
                    throw ConnectorRefusedException.of(ConnectorCodes.STATE, THE_CONNECTOR + connector.id()
                            + " commits the part " + put.getKey() + " with a state that is not JSON");
                }
                changed.set(put.getKey(), node);
                normal.put(put.getKey(), node.toString());
            }
            for (String removed : changes.removes()) {
                ConnectorRefusedException.requirePart(connector.id(), removed);
                changed.putNull(removed);
                size += removed.length();
            }
            if (size > ConnectorRefusedException.MOST_COMMIT_BYTES) {
                throw ConnectorRefusedException.of(ConnectorCodes.STATE, THE_CONNECTOR + connector.id()
                        + " commits changes of " + size + " bytes, more than "
                        + ConnectorRefusedException.MOST_COMMIT_BYTES);
            }
            normal.forEach(WalkLoop.this::put);
            changes.removes().forEach(WalkLoop.this::remove);
            ArrayNode released = JsonNodeFactory.instance.arrayNode();
            batch.forEach(position -> released.add(TopicState.hash(position)));
            ObjectNode content = JsonNodeFactory.instance.objectNode();
            content.set(PARTS, changed);
            content.set(RELEASED, released);
            ObjectNode fields = fields();
            fields.put("entries", batch.size());
            if (!restarts.isEmpty()) {
                fields.set("restarts", restarts);
                restarts = JsonNodeFactory.instance.arrayNode();
            }
            writer.writeRecord(new PageRecord(RecordPosition.WALK, key, fields,
                    summary(RecordPosition.WALK, false), CONTENT, bytes(content), null));
            batch.clear();
            recordsSinceCheckpoint++;
            bytesSinceCheckpoint += size;
            if (recordsSinceCheckpoint >= settings.checkpointRecords()
                    || bytesSinceCheckpoint >= Math.max(MIB, stateBytes)) {
                checkpoint();
            }
        }

        @Override
        public void restarted(String part, String code) {
            requireNotStopped();
            try {
                onWalker("restarts a part");
                control.check();
                ConnectorRefusedException.requirePart(connector.id(), part);
            } catch (ConnectorRefusedException e) {
                throw stopWith(e);
            }
            if (code == null || !codes.contains(code)) {
                throw stopWith(ConnectorRefusedException.of(ConnectorCodes.UNKNOWN_CODE, THE_CONNECTOR
                        + connector.id() + " restarts a part with a code its keywords do not declare: the provider is"
                        + " broken"));
            }
            // the positions the part wrote in the pass are asked for again as repeats, which store nothing
            ObjectNode restart = restarts.addObject();
            restart.put("part", part);
            restart.put("code", code);
            LOG.info("The source of {} restarted the part {} ({})", connector.id(), part, code);
        }

        @Override
        public WalkState state() {
            return this;
        }

        @Override
        public WalkTasks tasks() {
            requireNotStopped();
            Tasks group = new Tasks();
            openGroups.add(group);
            return group;
        }

        @Override
        public long maxBodyBytes() {
            return maxBodyBytes;
        }

        @Override
        public Optional<String> configuration(String configurationKey) {
            if (configurationKey == null || configurationKey.isBlank()) {
                throw madeByDc(new IllegalArgumentException("A key of a connector's configuration is blank"));
            }
            String full = "data.collector.connector." + connector.feature() + "." + configurationKey;
            return configuration.contains(full) ? Optional.ofNullable(configuration.get(full)) : Optional.empty();
        }

        @Override
        public void check() {
            control.check();
        }

        @Override
        public long pass() {
            return pass;
        }

        @Override
        public boolean resumed() {
            return resumed;
        }

        @Override
        public Optional<String> part(String part) {
            return Optional.ofNullable(parts.get(part));
        }

        @Override
        public List<String> parts() {
            return List.copyOf(parts.keySet());
        }
    }

    // a place of the stream the walk asked for
    private final class Place implements StreamSlot {
        private final Slot slot;
        private final AtomicBoolean done = new AtomicBoolean();

        Place(Slot slot) {
            this.slot = slot;
        }

        @Override
        public String position() {
            return slot.position();
        }

        @Override
        public boolean repeated() {
            return false;
        }

        @Override
        public void entry(String contentKey, byte[] json, Answer from) {
            open(contentKey);
            writer.entry(slot, contentKey, json.clone(), own(from).info(), new LinkedHashMap<>());
        }

        @Override
        public void document(String contentKey, Answer answer) {
            open(contentKey);
            WalkAnswer own = own(answer);
            writer.document(slot, contentKey, own.bytes(), own.info());
        }

        @Override
        public void record(String contentKey, byte[] json) {
            open(contentKey);
            writer.storeRecord(slot, contentKey, json.clone());
        }

        @Override
        public void done() {
            if (done.compareAndSet(false, true)) {
                finished.incrementAndGet();
                writer.done(slot);
            }
        }

        private void open(String contentKey) {
            if (done.get()) {
                throw madeByDc(new IllegalStateException("The stream slot is done: nothing more is stored in it"));
            }
            requireNotStopped();
            try {
                ConnectorRefusedException.requireContentKey(connector.id(), contentKey);
            } catch (ConnectorRefusedException e) {
                throw stopWith(e);
            }
        }

        private WalkAnswer own(Answer answer) {
            if (!(answer instanceof WalkAnswer own) || own.loop() != WalkLoop.this) {
                throw madeByDc(new IllegalArgumentException(THE_CONNECTOR + connector.id() + " stores a response dc did"
                        + " not return to its walk"));
            }
            return own;
        }
    }

    // a place at a position asked for before in the pass: it checks what the walk stores and stores nothing
    private final class Repeated implements StreamSlot {
        private final String position;
        private final AtomicBoolean done = new AtomicBoolean();

        Repeated(String position) {
            this.position = position;
        }

        @Override
        public String position() {
            return position;
        }

        @Override
        public boolean repeated() {
            return true;
        }

        @Override
        public void entry(String contentKey, byte[] json, Answer from) {
            check(contentKey, from);
        }

        @Override
        public void document(String contentKey, Answer answer) {
            check(contentKey, answer);
        }

        @Override
        public void record(String contentKey, byte[] json) {
            check(contentKey, null);
        }

        @Override
        public void done() {
            done.set(true);
        }

        private void check(String contentKey, Answer answer) {
            if (done.get()) {
                throw madeByDc(new IllegalStateException("The stream slot is done: nothing more is stored in it"));
            }
            requireNotStopped();
            try {
                ConnectorRefusedException.requireContentKey(connector.id(), contentKey);
            } catch (ConnectorRefusedException e) {
                throw stopWith(e);
            }
            if (answer != null && (!(answer instanceof WalkAnswer own) || own.loop() != WalkLoop.this)) {
                throw madeByDc(new IllegalArgumentException(THE_CONNECTOR + connector.id() + " stores a response dc did"
                        + " not return to its walk"));
            }
        }
    }

    // an answer dc gave the walk: without the cookies the source sets
    private final class WalkAnswer implements Answer {
        private final int status;
        private final Map<String, List<String>> headers;
        private final byte[] body;
        private final FetchInfo info;

        WalkAnswer(Fetched fetched) {
            this(fetched.response().statusCode(), kept(fetched), fetched.response().body(), fetched.info());
        }

        WalkAnswer(int status, Map<String, List<String>> headers, byte[] body, FetchInfo info) {
            this.status = status;
            this.headers = headers;
            this.body = body == null ? new byte[0] : body;
            this.info = info;
        }

        WalkLoop loop() {
            return WalkLoop.this;
        }

        @Override
        public int status() {
            return status;
        }

        @Override
        public Map<String, List<String>> headers() {
            return headers;
        }

        @Override
        public Optional<String> header(String name) {
            return headers.entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase(name))
                    .flatMap(header -> header.getValue().stream()).findFirst();
        }

        @Override
        public byte[] body() {
            return body.clone();
        }

        // the body itself, for the stream
        byte[] bytes() {
            return body;
        }

        @Override
        public String contentType() {
            return header("Content-Type").orElse(null);
        }

        @Override
        public FetchInfo info() {
            return info;
        }

        @Override
        public String toString() {
            return "Answer[status=" + status + ", " + body.length + " bytes]";
        }
    }

    // the headers of an answer without the cookies the source sets
    private static Map<String, List<String>> kept(Fetched fetched) {
        Map<String, List<String>> kept = new LinkedHashMap<>();
        fetched.response().headers().asMap().forEach((name, given) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            if (!lower.equals("set-cookie") && !lower.equals("set-cookie2")) {
                kept.put(name, List.copyOf(given));
            }
        });
        return Collections.unmodifiableMap(kept);
    }

    // a download: its body in a temporary file, or in memory when the answer was not written to one, given in parts of
    // at most the bytes one message of the store holds
    private final class FileDownload implements Download {
        private final Fetched fetched;
        private final Map<String, List<String>> headers;
        private final Path file;
        private final long size;
        private final AtomicBoolean closed = new AtomicBoolean();

        FileDownload(Fetched fetched) {
            this.fetched = fetched;
            this.headers = kept(fetched);
            this.file = fetched.file() == null ? null : fetched.file().getFile();
            long bytes;
            try {
                bytes = file == null ? body().length : Files.size(file);
            } catch (IOException e) {
                fetched.deleteFile();
                throw madeByDc(new UncheckedIOException(e));
            }
            this.size = bytes;
        }

        private byte[] body() {
            byte[] body = fetched.body();
            return body == null ? new byte[0] : body;
        }

        @Override
        public int status() {
            return fetched.response().statusCode();
        }

        @Override
        public Optional<String> header(String name) {
            return headers.entrySet().stream().filter(header -> header.getKey().equalsIgnoreCase(name))
                    .flatMap(header -> header.getValue().stream()).findFirst();
        }

        @Override
        public String contentType() {
            return header("Content-Type").orElse(null);
        }

        @Override
        public FetchInfo info() {
            return fetched.info();
        }

        @Override
        public long size() {
            return size;
        }

        @Override
        public int parts() {
            long most = Math.max(1, maxBodyBytes);
            return size == 0 ? 1 : (int) ((size + most - 1) / most);
        }

        @Override
        public Answer part(int index) {
            Objects.checkIndex(index, parts());
            if (closed.get()) {
                throw madeByDc(new IllegalStateException("The download is closed"));
            }
            long most = Math.max(1, maxBodyBytes);
            long from = index * most;
            int length = (int) Math.min(most, size - from);
            byte[] bytes;
            if (file == null) {
                bytes = Arrays.copyOfRange(body(), (int) from, (int) from + length);
            } else {
                bytes = new byte[length];
                try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
                    ByteBuffer buffer = ByteBuffer.wrap(bytes);
                    while (buffer.hasRemaining()) {
                        if (channel.read(buffer, from + buffer.position()) < 0) {
                            throw new IOException("The file of a download ended before its size");
                        }
                    }
                } catch (IOException e) {
                    throw madeByDc(new UncheckedIOException(e));
                }
            }
            return new WalkAnswer(status(), headers, bytes, fetched.info());
        }

        @Override
        public void close() {
            if (closed.compareAndSet(false, true)) {
                fetched.deleteFile();
            }
        }

        @Override
        public String toString() {
            return "Download[status=" + status() + ", " + size + " bytes]";
        }
    }

    // work of the walk at once, each piece holding a place of the run unless it is forked from a piece that holds one
    private final class Tasks implements WalkTasks {
        private final Thread owner = Thread.currentThread();
        private final long made = groupsMade.incrementAndGet();
        private final TaskGroup group = TaskGroup.failFast();
        private boolean closed;

        @Override
        public void fork(Work work) {
            if (Thread.currentThread() != owner || closed) {
                throw madeByDc(new IllegalStateException("Only the thread that created a group of work forks into it,"
                        + " and only until it is closed"));
            }
            requireNotStopped();
            control.check();
            boolean nested = IN_TASK.orElse(false);
            // the work takes its place on its own thread, once it starts: work the group never starts, after another
            // failed, holds none. The groups the work leaves open are closed when it ends
            group.fork(() -> {
                if (!nested) {
                    places.take();
                }
                try {
                    ScopedValue.where(IN_TASK, Boolean.TRUE).call(() -> {
                        try {
                            work.run();
                        } finally {
                            closeLeftOpen();
                        }
                        return null;
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RunFailedException(e);
                } finally {
                    if (!nested) {
                        places.give();
                    }
                }
            });
        }

        @Override
        public void join() throws InterruptedException {
            if (Thread.currentThread() != owner) {
                throw madeByDc(new IllegalStateException("Only the thread that created a group of work joins it"));
            }
            group.join();
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                openGroups.remove(this);
                group.close();
            }
        }
    }
}
