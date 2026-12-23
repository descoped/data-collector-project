package io.descoped.dc.core.journey;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.error.RunFailedException;
import io.descoped.dc.api.fetch.FetchInfo;
import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.Value;
import io.descoped.dc.api.model.api.Form;
import io.descoped.dc.api.model.api.Method;
import io.descoped.dc.api.model.api.Multipart;
import io.descoped.dc.api.model.api.Next;
import io.descoped.dc.api.model.api.Request;
import io.descoped.dc.api.model.api.Restart;
import io.descoped.dc.api.model.api.Retry;
import io.descoped.dc.api.model.api.Text;
import io.descoped.dc.api.model.journey.AnswerWait;
import io.descoped.dc.api.model.journey.ByRequests;
import io.descoped.dc.api.model.journey.Journey;
import io.descoped.dc.api.model.journey.JourneyRequest;
import io.descoped.dc.core.api.Functions;
import io.descoped.dc.core.api.Stops;
import io.descoped.dc.core.document.DocumentKind;
import io.descoped.dc.core.engine.Doc;
import io.descoped.dc.core.engine.EntryLimit;
import io.descoped.dc.core.engine.Fetched;
import io.descoped.dc.core.engine.FetchedResponse;
import io.descoped.dc.core.engine.JourneyRestarted;
import io.descoped.dc.core.engine.Listing;
import io.descoped.dc.core.engine.MarkValues;
import io.descoped.dc.core.engine.PageRecord;
import io.descoped.dc.core.engine.PageTopic;
import io.descoped.dc.core.engine.QueryRunner;
import io.descoped.dc.core.engine.RecordPosition;
import io.descoped.dc.core.engine.RequestSender;
import io.descoped.dc.core.engine.RunControl;
import io.descoped.dc.core.engine.StartRun;
import io.descoped.dc.core.engine.StreamWriter;
import io.descoped.dc.core.engine.TopicState;
import io.descoped.dc.core.http.Headers;
import io.descoped.dc.core.security.Masking;
import io.descoped.dc.core.value.ValueText;
import io.descoped.dc.core.value.Values;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.Set;

/**
 * The run of a journey by requests, the start of its specification: its requests one at a time, in order, on the
 * run's thread, then the answer to the last, which the journey's steps read as a function's response
 * ({@code Functions}), beside the values its requests read; and its records in the page topic, which a later run
 * goes on from.
 * <p>
 * Each request is sent as a request function's ({@link RequestSender#sendForJourney}): every attempt passes the limiter
 * of its host, the address guard and the redirects, with the credentials bound to its origin, the login it names and
 * the most of a body. It sees the specification's parameters and the {@code next} values of the requests before it;
 * its own {@code next} lines read its answer, and what they read is a value of the journey, which every later request
 * and the journey's steps see. A request with a {@code wait for} is sent again, every so often, until its answer
 * matches the wait (compared as a feed's {@code stop when} compares, {@link Stops}); an answer that does not match when
 * the next attempt would start past the wait's bound fails the run ({@value #TIMEOUT}), and so does a status its
 * {@code accept} lines do not take. The {@code next} lines of such a request read the answer that matched.
 * <p>
 * <b>Its records.</b> The journey's records are of the kind {@value RecordPosition#JOURNEY}, under one key, the hash
 * of {@code journey} and its id ({@link #key}), in layout {@value RecordPosition#LAYOUT}. Each holds the hash of the
 * parameters of the specification its requests read ({@code values}, a secret name left out, as a listing's), the
 * index of the last request done ({@code step}, -1 before the first), the values read so far ({@code journeyValues}),
 * how this run came to the pass ({@code from}: {@code start}, {@code resumed} or {@code restart}, with the
 * {@code status}), and where it is ({@code handedOver}, {@code ended}):
 * <ul>
 *   <li>after each request's answer is read and its values known, and before the next request is sent, a record of
 *       that request; the last request's is the hand-over, {@code handedOver}, written before the steps start, so
 *       before the {@code pass} of any listing they reach, with the answer beside it, under {@value #ANSWER}, which
 *       a run that goes on from it gives the steps again ({@link #answer}): its body, and in the manifest of the
 *       page topic its URLs as the stream keeps them, its status, type, duration and validators, never the
 *       headers sent or any other header of the answer;</li>
 *   <li>once the steps are done ({@link #ended}), after every listing they reached has its {@code end}, the record
 *       that ends the pass, {@code ended}. A run the task's limit cut writes none: a listing may not have ended.</li>
 * </ul>
 * A value of the journey is stored, so it never reads a secret (the checks), and is at most
 * {@value Functions#MOST_CARRIED} bytes as text ({@value Functions#CARRY_TOO_LONG}).
 * <p>
 * <b>How a run comes to it.</b> By the summary of its key in the state the run starts with ({@link TopicState#summary}):
 * <table>
 * <caption>How a journey starts</caption>
 * <tr><th>Its summary</th><th>The same values</th><th>Other values</th></tr>
 * <tr><td>none</td><td colspan="2">a new pass from its first request</td></tr>
 * <tr><td>a request done, not handed over</td><td>it goes on at the request after it, with the values read so far:
 * the request whose record was not written is sent again</td><td rowspan="3">a new pass from its first request; the
 * listings of its steps replace the passes they did not end, as other values make them</td></tr>
 * <tr><td>handed over, not ended</td><td>no request is sent: its steps run on the answer the hand-over kept, with the
 * values read, and each listing goes on by its own records</td></tr>
 * <tr><td>ended</td><td>a new pass from its first request</td></tr>
 * </table>
 * A journey with a {@code restart when status} line takes those statuses from the first request it sends after a
 * request done in an earlier run, and, in a run that goes on after the hand-over, the first request its steps send
 * takes them ({@link #afterHandOver}, {@code Functions}): such an answer starts the journey over at its first
 * request, in a new pass ({@code from} {@code restart}). A second refusal in the run fails it.
 * <p>
 * Nothing of a browser holds: there is none, no origin the operator lists and no encryption is asked for. The run
 * writes nothing to the stream; what its steps store is written by them, as a request function's steps write.
 */
public final class ApiJourneyRun implements StartRun {

    /**
     * The code of a wait whose answer did not match within its bound, as the code of a step of a journey in a browser
     * that did not end within its deadline.
     */
    static final String TIMEOUT = "journey.timeout";

    /**
     * The content key of the answer the hand-over keeps beside its record.
     */
    static final String ANSWER = "answer";

    private static final String KIND = "kind";
    private static final String FUNCTION = "function";
    private static final String VALUES = "values";
    private static final String STEP = "step";
    private static final String JOURNEY_VALUES = "journeyValues";
    private static final String FROM = "from";
    private static final String STATUS = "status";
    private static final String HANDED_OVER = "handedOver";
    private static final String ENDED = "ended";
    private static final String ANSWERED = "answered";
    private static final String SHOWN_URL = "shownUrl";
    private static final String SHOWN_FINAL_URL = "shownFinalUrl";
    private static final ObjectMapper JSON = new ObjectMapper();
    // the headers of an answer the hand-over keeps: the validators and the coding its manifest records
    private static final Set<String> KEPT_HEADERS = Set.of("etag", "last-modified", "content-encoding");

    // how a run comes to the pass of its journey
    private enum From {
        START, RESUMED, RESTART;

        String text() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private final Journey journey;
    private final ByRequests walk;
    private final List<String> accepts;
    private final QueryRunner queries;
    private final Map<String, Object> parameters;
    private final RunControl control;
    private final StreamWriter writer;
    private final TopicState committed;
    private final EntryLimit limit;
    private final Masking masking;
    private final String key;
    // this run's pass: the hash of the values it reads, how the run came to it and the status of a restart
    private String values;
    private From from;
    private int status;
    // the values read so far, and the answer the steps run on
    private final Map<String, Object> journeyValues = new LinkedHashMap<>();
    private Fetched last;
    // whether this run goes on after the hand-over of an earlier one, and sent none of the journey's requests
    private boolean afterHandOver;

    private ApiJourneyRun(Journey journey, ByRequests walk, List<String> accepts, QueryRunner queries,
                          Map<String, Object> parameters, RunControl control, StreamWriter writer,
                          TopicState committed, EntryLimit limit, Masking masking) {
        this.journey = journey;
        this.walk = walk;
        this.accepts = accepts;
        this.queries = queries;
        this.parameters = parameters;
        this.control = control;
        this.writer = writer;
        this.committed = committed;
        this.limit = limit;
        this.masking = masking;
        this.key = key(journey.id());
    }

    /**
     * The run of a journey by requests.
     *
     * @param journey    the journey, by requests
     * @param accepts    the {@code Accept} of each of its requests, in order, that dc sends when the text sets none
     * @param queries    the run's queries
     * @param parameters the values of the specification's parameters
     * @param control    the run's control
     * @param writer     the writer of the run's stream, which writes the journey's records
     * @param committed  what the run read when it started
     * @param limit      the task's limit of entries
     * @param masking    the masking in the journey, which tells a secret name
     * @return the run
     */
    public static ApiJourneyRun of(Journey journey, List<String> accepts, QueryRunner queries,
                                   Map<String, Object> parameters, RunControl control, StreamWriter writer,
                                   TopicState committed, EntryLimit limit, Masking masking) {
        if (!(journey.walk() instanceof ByRequests walk)) {
            throw new IllegalArgumentException("The journey " + journey.id() + " walks in a browser");
        }
        if (accepts.size() != walk.requests().size()) {
            throw new IllegalArgumentException("An Accept for each request of the journey " + journey.id());
        }
        return new ApiJourneyRun(journey, walk, List.copyOf(accepts), queries, parameters,
                Objects.requireNonNull(control, "control"), writer, committed, limit, masking);
    }

    /**
     * The key of the records of a journey: the hash of {@code journey} and its id.
     *
     * @param journey the id of the journey
     * @return the key, 16 hex digits
     */
    static String key(String journey) {
        return MarkValues.key(RecordPosition.JOURNEY, journey);
    }

    /**
     * Whether this is the run of a journey.
     *
     * @param function the journey
     * @return {@code true} when it is this run's
     */
    @Override
    public boolean isOf(Function function) {
        return journey.equals(function);
    }

    /**
     * Sends the journey's requests from where its records say, each read and recorded before the next is sent, and
     * records the hand-over; or, when it handed over before and did not end, sends none and gives the answer it kept.
     *
     * @param sender what sends the requests
     * @return the answer to the last request, which the journey's steps read
     * @throws InterruptedException when the thread is interrupted while a wait waits or a record is read back
     */
    @Override
    public Fetched run(RequestSender sender) throws InterruptedException {
        values = valuesHash();
        int first = resume();
        if (first == walk.requests().size()) {
            return last;
        }
        boolean restartable = walk.restart() != null && from == From.RESUMED;
        try {
            requests(sender, first, restartable);
        } catch (JourneyRestarted restarted) {
            restart(restarted.status());
            requests(sender, 0, false);
        }
        return last;
    }

    /**
     * The values the journey's requests read, by name, once it has run.
     *
     * @return the values
     */
    @Override
    public Map<String, Object> values() {
        return Collections.unmodifiableMap(journeyValues);
    }

    /**
     * Ends the pass, once the journey's steps are done and every listing they reached has written its {@code end}: the
     * record that says so. A run the task's limit cut ends nothing.
     */
    @Override
    public void ended() {
        if (limit.isReached()) {
            return;
        }
        ObjectNode fields = fields(walk.requests().size() - 1);
        fields.put(HANDED_OVER, true);
        fields.put(ENDED, true);
        writer.writeRecord(new PageRecord(RecordPosition.JOURNEY, key, fields, summary(fields), null, null, null));
    }

    /**
     * The statuses of its {@code restart when status} line, when this run goes on after the hand-over of an earlier
     * one: the job the hand-over left may have expired since, which the first request of its steps tells.
     *
     * @return the statuses, or {@code null} when the run sent the journey's requests, or the journey has none
     */
    @Override
    public Restart afterHandOver() {
        return afterHandOver ? walk.restart() : null;
    }

    /**
     * Starts the journey over at its first request, in a new pass, once the source refused the first request of the
     * steps after the hand-over with a status of {@link #afterHandOver}: its record says so before the request is
     * sent, and the answer to the last request is the new hand-over.
     *
     * @param sender what sends the requests
     * @param status the status the source refused with
     * @return the answer to the last request, which the journey's steps read
     * @throws InterruptedException when the thread is interrupted while a wait waits
     */
    @Override
    public Fetched restart(RequestSender sender, int status) throws InterruptedException {
        afterHandOver = false;
        restart(status);
        requests(sender, 0, false);
        return last;
    }

    // how the run comes to the journey, by the summary of its key: the index of the first request it sends, all of
    // them when the journey handed over
    private int resume() throws InterruptedException {
        ObjectNode summary = committed.summary(key);
        if (summary == null || !RecordPosition.JOURNEY.equals(summary.path(KIND).asText())
                || !values.equals(summary.path(VALUES).asText(null)) || summary.path(ENDED).asBoolean()) {
            from = From.START;
            return 0;
        }
        from = From.RESUMED;
        if (summary.get(JOURNEY_VALUES) instanceof ObjectNode read) {
            read.properties().forEach(entry -> journeyValues.put(entry.getKey(),
                    MarkValues.value(entry.getValue())));
        }
        if (summary.path(HANDED_OVER).asBoolean()) {
            last = answer(summary);
            afterHandOver = true;
            return walk.requests().size();
        }
        return summary.path(STEP).asInt(-1) + 1;
    }

    // the requests from the first given, each recorded once read; the first one sent takes the restart statuses when
    // the run goes on from a record
    private void requests(RequestSender sender, int first, boolean restartable) throws InterruptedException {
        List<JourneyRequest> requests = walk.requests();
        for (int i = first; i < requests.size(); i++) {
            control.check();
            JourneyRequest request = requests.get(i);
            boolean restarts = restartable && i == first;
            Request function = request.asRequest(journey.id());
            if (restarts) {
                function = Functions.restarting(function, walk.restart());
            }
            Retry retry = request.method() == Method.GET ? request.retry() : null;
            Map<String, Object> variables = variables();
            Fetched fetched = request.until() == null
                    ? sender.sendForJourney(function, accepts.get(i), variables, retry)
                    : waitFor(sender, function, i, request.until(), variables, retry, restarts);
            int answered = fetched.response().statusCode();
            if (restarts && walk.restart().statuses().contains(answered)) {
                throw new JourneyRestarted(answered);
            }
            readNext(request, fetched.document(), variables);
            last = fetched;
            writeRecord(i, i == requests.size() - 1, fetched);
        }
    }

    // the values a request's next lines read from its answer, kept as the journey's values and seen by what follows
    private void readNext(JourneyRequest request, Doc document, Map<String, Object> variables) {
        for (Next next : request.next()) {
            Object value = queries.next(next, "the journey '" + journey.id() + "'", document, document, variables);
            fits(next.name(), value);
            journeyValues.put(next.name(), value);
            variables.put(next.name(), value);
        }
    }

    // the record of a request once its answer is read; the last request's is the hand-over
    private void writeRecord(int step, boolean handOver, Fetched fetched) {
        ObjectNode fields = fields(step);
        if (!handOver) {
            writer.writeRecord(new PageRecord(RecordPosition.JOURNEY, key, fields, summary(fields), null, null, null));
        } else {
            // the hand-over, with the answer its steps run on, which a run that goes on from it gives them again
            fields.put(HANDED_OVER, true);
            fields.set(ANSWERED, answered(fetched));
            writer.writeRecord(new PageRecord(RecordPosition.JOURNEY, key, fields, summary(fields), ANSWER,
                    fetched.body(), kept(fetched.info())));
        }
    }

    // the journey's first request again, in a new pass; its record says so, before the request is sent
    private void restart(int refused) {
        from = From.RESTART;
        status = refused;
        journeyValues.clear();
        ObjectNode fields = fields(-1);
        writer.writeRecord(new PageRecord(RecordPosition.JOURNEY, key, fields, summary(fields), null, null, null));
    }

    // the variables of a request: the specification's parameters and the values read so far
    private Map<String, Object> variables() {
        Map<String, Object> variables = new LinkedHashMap<>(parameters);
        variables.putAll(journeyValues);
        return variables;
    }

    // a request sent again every so often until its answer matches its wait, within the wait's bound: an attempt that
    // would start past it is not sent. A restart status of the first request a run goes on with ends the wait
    private Fetched waitFor(RequestSender sender, Request function, int index, AnswerWait until,
                            Map<String, Object> variables, Retry retry, boolean restarts) throws InterruptedException {
        String what = "The wait of the request " + (index + 1) + " of the journey '" + journey.id() + "'";
        long begun = System.nanoTime();
        while (true) {
            Fetched fetched = sender.sendForJourney(function, accepts.get(index), variables, retry);
            if (restarts && walk.restart().statuses().contains(fetched.response().statusCode())) {
                return fetched;
            }
            Doc document = fetched.document();
            Object left = queries.value(until.left(), document, document, variables);
            Object right = queries.value(until.right(), document, document, variables);
            if (Stops.compare(what, left, until.comparison(), right)) {
                return fetched;
            }
            Duration waited = Duration.ofNanos(System.nanoTime() - begun);
            if (waited.plus(until.every()).compareTo(until.upTo()) > 0) {
                throw new RunFailedException(TIMEOUT + ": The response to the request " + (index + 1)
                        + " of the journey " + journey.id() + " did not match its wait within its " + until.upTo());
            }
            Thread.sleep(until.every());
            control.check();
        }
    }

    // a value of the journey is stored, so it is never longer than a carried value may be
    private void fits(String name, Object value) {
        if (ValueText.of(value).getBytes(StandardCharsets.UTF_8).length > Functions.MOST_CARRIED) {
            throw new RunFailedException(Functions.CARRY_TOO_LONG + ": The value " + name + " of the journey '"
                    + journey.id() + "' is longer than " + Functions.MOST_CARRIED + " bytes");
        }
    }

    // the hash of the parameters of the specification the journey's requests read, a secret name left out, and one
    // a secret header reads
    private String valuesHash() {
        Set<String> read = new LinkedHashSet<>();
        Map<String, List<Value>> headers = new LinkedHashMap<>();
        for (JourneyRequest request : walk.requests()) {
            read.addAll(Values.names(request.url()));
            request.headers().forEach((name, written) -> {
                headers.computeIfAbsent(name, _ -> new ArrayList<>()).addAll(written);
                written.forEach(value -> read.addAll(Values.names(value)));
            });
            switch (request.body()) {
                case Text(var value) -> read.addAll(Values.names(value));
                case Form(var value) -> read.addAll(Values.names(value));
                case Multipart(var parts) -> parts.forEach(part -> read.addAll(Values.names(part.value())));
                case null, default -> {
                    // no body, or one whose values its signer reads
                }
            }
        }
        List<String> names = parameters.keySet().stream().filter(read::contains).toList();
        return Listing.values(names, headers, parameters, masking);
    }

    // the fields of a record of the journey after its request of the index; -1 before its first
    private ObjectNode fields(int step) {
        ObjectNode fields = JsonNodeFactory.instance.objectNode();
        fields.put(FUNCTION, journey.id());
        fields.put(VALUES, values);
        fields.put(FROM, from.text());
        if (from == From.RESTART) {
            fields.put(STATUS, status);
        }
        fields.put(STEP, step);
        ObjectNode read = fields.putObject(JOURNEY_VALUES);
        journeyValues.forEach((name, value) -> read.set(name, MarkValues.json(value)));
        return fields;
    }

    private static ObjectNode summary(ObjectNode fields) {
        ObjectNode summary = JsonNodeFactory.instance.objectNode();
        summary.put(KIND, RecordPosition.JOURNEY);
        summary.setAll(fields.deepCopy());
        return summary;
    }

    // what the hand-over's mark keeps of the last answer: its URLs as a log shows them. All else of it is in the
    // manifest of the record, as the stream keeps it, never the URL it asked for with what a secret, a setting or a
    // call wrote in it, nor a hop to another origin whole
    private static ObjectNode answered(Fetched fetched) {
        ObjectNode answered = JsonNodeFactory.instance.objectNode();
        answered.put(SHOWN_URL, fetched.shown().url());
        answered.put(SHOWN_FINAL_URL, fetched.shown().finalUrl());
        return answered;
    }

    // what the page topic keeps of the fetch of the last answer: no header sent, and of the answer's headers only the
    // validators and the coding, which its manifest records
    private static FetchInfo kept(FetchInfo info) {
        Map<String, List<String>> headers = new LinkedHashMap<>();
        info.responseHeaders().forEach((name, written) -> {
            if (KEPT_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                headers.put(name.toLowerCase(Locale.ROOT), written);
            }
        });
        return new FetchInfo(info.fetcher(), info.correlationIds(), info.url(), info.finalUrl(), info.redirects(),
                info.status(), Map.of(), headers, info.contentType(), info.durationNanoSeconds(), info.details(),
                info.kind());
    }

    // the answer the hand-over kept, read back from its record, as the response the steps run on: its body, and from
    // the record's manifest its URLs as the stream keeps them (masked, a hop to another origin by its origin alone),
    // its status, type, duration and validators, so that a store of it writes the manifest an undisturbed run writes,
    // but the headers the page topic does not keep
    private Fetched answer(ObjectNode summary) throws InterruptedException {
        TopicState.Kept kept = committed.document(summary.get(PageTopic.RECORD_AT), key, ANSWER);
        JsonNode answered = summary.get(ANSWERED);
        JsonNode metadata = kept == null ? null : metadata(kept.manifest());
        if (kept == null || kept.content() == null || answered == null || metadata == null) {
            throw new RunFailedException("The journey " + journey.id() + " handed over, and the response its hand-over"
                    + " kept cannot be read back from the page topic");
        }
        byte[] body = kept.content();
        JsonNode meta = metadata.path("metadata");
        String url = text(meta, "url");
        String finalUrl = meta.has("final-url") ? text(meta, "final-url") : url;
        Map<String, List<String>> headers = new LinkedHashMap<>();
        for (String name : KEPT_HEADERS.stream().sorted().toList()) {
            String value = text(meta, name);
            if (value != null) {
                headers.put(name, List.of(value));
            }
        }
        String contentType = text(meta, "content-type");
        DocumentKind kind = DocumentKind.of(contentType, body);
        OptionalInt answeredStatus = OptionalInt.of(metadata.path("http-info").path("statusCode").asInt());
        FetchedResponse response = new FetchedResponse(finalUrl, new Headers(headers), answeredStatus, body, null,
                contentType);
        FetchInfo info = new FetchInfo(FetchInfo.HTTP, List.of(), url, finalUrl, meta.path("redirects").asInt(),
                answeredStatus, Map.of(), headers, contentType, meta.path("request-duration-nano-time").asLong(),
                Map.of(), kind.label());
        return new Fetched(response, info, finalUrl, new Fetched.Shown(answered.path(SHOWN_URL).asText(null),
                answered.path(SHOWN_FINAL_URL).asText(null)), null, Doc.response(body, kind));
    }

    // the manifest's entry of the answer, or null when it has none
    private static JsonNode metadata(byte[] manifest) {
        if (manifest == null) {
            return null;
        }
        try {
            for (JsonNode content : JSON.readTree(manifest)) {
                if (ANSWER.equals(content.path("metadata").path("content-key").asText(null))) {
                    return content;
                }
            }
            return null;
        } catch (IOException _) {
            return null;
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }
}
