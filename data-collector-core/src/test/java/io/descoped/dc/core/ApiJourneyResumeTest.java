package io.descoped.dc.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.descoped.dc.api.content.ClosedContentStreamException;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.content.ContentStreamBuffer;
import io.descoped.dc.api.content.ContentStreamConsumer;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.StreamGuarantees;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.simulator.ScriptedSource.Received;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The records of a journey by requests in the page topic: a run that stops after any request, or after the hand-over,
 * goes on from them and sends nothing they record again, and the stream is the one an undisturbed run writes. A run
 * after the journey ended starts a new pass. A source that refuses the first request a run goes on with, with a
 * restart status, starts the journey over, once; and other values of the parameters start a new pass. Each test is the text of a specification (EngineCase) against a source it scripts.
 */
class ApiJourneyResumeTest {

    static final String TOPIC = "jobs";

    // create a job, ask for its parts, wait until it is ready, then hand over: a list of the last answer's summary and
    // a feed of the job's batches; each create makes a new job. The blank is more lines of the journey
    static final String JOB = """
            specification JOB "a job" {
              uses api 1, journey 1, jq 1
              topic "jobs"
              parameter since = 0
              source "https://source.test"

              journey job {
                post "/jobs?since=${since}" {
                  accept 201
                  next jobId = jq '.id'
                }
                get "/jobs/${jobId}" {
                  next parts = jq '.parts'
                }
                get "/jobs/${jobId}/ready" {
                  next ready = jq '.ready'
                }
            %s    items jq '.summary[]' key jq '.id' {
                  store summary
                }
                call batches(jobId = jobId, parts = parts)
              }

              feed batches(jobId, parts) "/jobs/${jobId}/batches/${batch}" {
                start batch = 0
                items jq '.items[]' key jq '.id' {
                  store entry
                }
                next batch = jq '.next'
              }
            }
            """;

    static final String UNDISTURBED_J1 = "s-j1 a b c";

    // the source: each create a new job; the paths a test names refused while they are named, and the paths of a job
    // that is gone answered 410
    static final class Source {
        final AtomicInteger jobs = new AtomicInteger();
        final Set<String> refused = ConcurrentHashMap.newKeySet();
        final Set<String> gone = ConcurrentHashMap.newKeySet();

        // the answer of a job's ready gives a validator and a header a session would set
        void headers(EngineCase engineCase) {
            Map<String, String> headers = new LinkedHashMap<>();
            headers.put("ETag", "\"v1\"");
            headers.put("x-session", "cookie-123");
            engineCase.source().answerHeaders(request -> request.path().endsWith("/ready") ? headers : Map.of());
        }

        Answer answer(Received request) {
            String path = request.path();
            if (refused.contains(path)) {
                return Answer.json(400, "{}");
            }
            if (gone.contains(path)) {
                return Answer.json(410, "{}");
            }
            if ("/jobs".equals(path)) {
                return Answer.json(201, "{\"id\": \"j" + jobs.incrementAndGet() + "\"}");
            }
            String job = path.split("/")[2];
            if (path.endsWith("/ready")) {
                return Answer.json("{\"ready\": true, \"summary\": [{\"id\": \"s-" + job + "\"}]}");
            }
            if (path.endsWith("/batches/0")) {
                return Answer.json("{\"items\": [{\"id\": \"a\"}, {\"id\": \"b\"}], \"next\": 1}");
            }
            if (path.endsWith("/batches/1")) {
                return Answer.json("{\"items\": [{\"id\": \"c\"}], \"next\": null}");
            }
            return Answer.json("{\"parts\": 2}");
        }
    }

    static Source scripted(EngineCase engineCase) {
        Source source = new Source();
        engineCase.source().script(source::answer);
        return source;
    }

    // the journey's records in the page topic: from, step, and whether it handed over and ended
    static List<String> journeyRecords(EngineCase engineCase) throws InterruptedException {
        List<String> records = new ArrayList<>();
        for (PageRecords written : PageRecords.of(engineCase.store(), TOPIC)) {
            if ("journey".equals(written.position().kind())) {
                JsonNode mark = written.mark();
                records.add(mark.path("from").asText() + " " + mark.path("step").asInt()
                        + (mark.path("handedOver").asBoolean() ? " handedOver" : "")
                        + (mark.path("ended").asBoolean() ? " ended" : ""));
            }
        }
        return records;
    }

    static String positions(EngineCase engineCase) throws InterruptedException {
        return String.join(" ", engineCase.positions(TOPIC));
    }

    // the lines the source got from a given count on
    static List<String> since(EngineCase engineCase, int count) {
        List<String> lines = engineCase.source().lines();
        return lines.subList(count, lines.size());
    }

    // a run stopped at a request (its answer refused) goes on at that request: no request it recorded is sent again,
    // and the stream is the undisturbed one; the records say each step, the hand-over and the end
    @ParameterizedTest
    @CsvSource({
            "/jobs/j1, 'start 0', 'GET /jobs/j1,GET /jobs/j1/ready'",
            "/jobs/j1/ready, 'start 0,start 1', 'GET /jobs/j1/ready'"})
    @Timeout(60)
    void aRunStoppedAtARequestGoesOnAtIt(String refusedPath, String firstRecords, String resumedJourney)
            throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            source.refused.add(refusedPath);
            Ending stopped = engineCase.run(JOB.formatted(""));
            assertEquals(RunStatus.FAILED, stopped.status());
            assertEquals(List.of(firstRecords.split(",")), journeyRecords(engineCase));
            int sent = engineCase.source().lines().size();

            source.refused.clear();
            Ending resumed = engineCase.run(JOB.formatted(""));
            assertEquals(RunStatus.COMPLETED, resumed.status(), resumed.causes()::toString);
            List<String> expected = new ArrayList<>(List.of(resumedJourney.split(",")));
            expected.addAll(List.of("GET /jobs/j1/batches/0", "GET /jobs/j1/batches/1"));
            assertEquals(expected, since(engineCase, sent));
            assertEquals(1, source.jobs.get(), "one job is created");
            assertEquals(UNDISTURBED_J1, positions(engineCase));
            List<String> records = journeyRecords(engineCase);
            assertEquals(List.of("resumed 2 handedOver", "resumed 2 handedOver ended"),
                    records.subList(records.size() - 2, records.size()));
        }
    }

    // a run stopped after the hand-over sends none of the journey's requests again: its steps run on the answer the
    // hand-over kept, and each listing goes on by its own records
    @Test
    @Timeout(60)
    void aRunStoppedAfterTheHandOverSendsNoRequestOfTheJourneyAgain() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            Ending stopped = engineCase.run(JOB.formatted(""), RefusingContentStore.refusingFrom(engineCase.store(),
                    TOPIC, "b"));
            assertEquals(RunStatus.FAILED, stopped.status());
            assertEquals(List.of("start 0", "start 1", "start 2 handedOver"), journeyRecords(engineCase));
            int sent = engineCase.source().lines().size();

            Ending resumed = engineCase.run(JOB.formatted(""));
            assertEquals(RunStatus.COMPLETED, resumed.status(), resumed.causes()::toString);
            List<String> again = since(engineCase, sent);
            assertTrue(again.stream().allMatch(line -> line.startsWith("GET /jobs/j1/batches/")), again::toString);
            assertEquals(1, source.jobs.get(), "one job is created");
            assertEquals(UNDISTURBED_J1, positions(engineCase));
            assertEquals(List.of("start 0", "start 1", "start 2 handedOver", "resumed 2 handedOver ended"),
                    journeyRecords(engineCase));
        }
    }

    // a journey that ended starts a new pass in the next run, from its first request: a new job, whose entries a new
    // pass of each listing writes again
    @Test
    @Timeout(60)
    void aRunAfterTheJourneyEndedStartsANewPass() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            engineCase.run(JOB.formatted("")).assertCompleted();
            engineCase.run(JOB.formatted("")).assertCompleted();
            assertEquals(2, source.jobs.get());
            assertEquals(UNDISTURBED_J1 + " s-j2 a b c", positions(engineCase));
            assertEquals(List.of("start 0", "start 1", "start 2 handedOver", "start 2 handedOver ended",
                    "start 0", "start 1", "start 2 handedOver", "start 2 handedOver ended"), journeyRecords(engineCase));
        }
    }

    // other values of the parameters start a new pass: the request the earlier run stopped at is not gone on with
    @Test
    @Timeout(60)
    void otherValuesStartANewPass() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            source.refused.add("/jobs/j1");
            assertEquals(RunStatus.FAILED, engineCase.run(JOB.formatted("")).status());
            source.refused.clear();
            engineCase.settings().parameter("since", "5");
            int sent = engineCase.source().lines().size();
            engineCase.run(JOB.formatted("")).assertCompleted();
            assertEquals("POST /jobs?since=5", since(engineCase, sent).getFirst());
            assertEquals("s-j2 a b c", positions(engineCase));
        }
    }

    // the first request a run goes on with, refused with a restart status, starts the journey over at its first
    // request, in a new pass; a second refusal fails the run
    @Test
    @Timeout(60)
    void aRestartStatusStartsTheJourneyOverOnce() throws Exception {
        String text = JOB.formatted("    restart when status 410\n");
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            source.refused.add("/jobs/j1/ready");
            assertEquals(RunStatus.FAILED, engineCase.run(text).status());
            source.refused.clear();
            source.gone.add("/jobs/j1/ready");
            int sent = engineCase.source().lines().size();
            engineCase.run(text).assertCompleted();
            assertEquals(List.of("GET /jobs/j1/ready", "POST /jobs?since=0", "GET /jobs/j2", "GET /jobs/j2/ready",
                    "GET /jobs/j2/batches/0", "GET /jobs/j2/batches/1"), since(engineCase, sent));
            assertEquals("s-j2 a b c", positions(engineCase));
            List<String> records = journeyRecords(engineCase);
            assertEquals(List.of("start 0", "start 1", "restart -1", "restart 0", "restart 1",
                    "restart 2 handedOver", "restart 2 handedOver ended"), records);
        }
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            source.refused.add("/jobs/j1/ready");
            assertEquals(RunStatus.FAILED, engineCase.run(text).status());
            source.refused.clear();
            source.gone.add("/jobs/j1/ready");
            source.gone.add("/jobs/j2/ready");
            Ending twice = engineCase.run(text);
            assertEquals(RunStatus.FAILED, twice.status());
            assertEquals(2, source.jobs.get(), "the journey starts over once");
        }
    }

    static final ObjectMapper JSON = new ObjectMapper();
    static final String KEY = "k3y-in-the-url";
    static final String SIGNED = "PRESIGNED-signature";
    static final String OTHER = "https://other.test";

    @TempDir
    Path directory;

    // every message of the stream and of its page topic, as text, contents and manifests alike
    static List<String> everything(EngineCase engineCase) throws InterruptedException {
        List<String> texts = new ArrayList<>();
        for (String topic : List.of(TOPIC, TOPIC + "-pages")) {
            for (Message message : engineCase.messages(topic)) {
                texts.add(message.position());
                message.contents().keySet().forEach(key -> texts.add(message.text(key)));
            }
        }
        return texts;
    }

    // the manifest's entry of a content key of the message at a position, of a topic
    static ObjectNode manifest(EngineCase engineCase, String topic, String position, String key) throws Exception {
        for (Message message : engineCase.messages(topic)) {
            if (message.position().contains(position)) {
                for (JsonNode content : JSON.readTree(message.text("manifest.json"))) {
                    if (key.equals(content.path("metadata").path("content-key").asText())) {
                        return (ObjectNode) content;
                    }
                }
            }
        }
        throw new AssertionError("no " + key + " at " + position + " in " + topic);
    }

    // a job whose request reads a secret in its URL and is sent on to another origin with a pre-signed URL
    static final String KEYED = """
            specification KEYED "a job with a key in its URL" {
              uses api 1, journey 1, jq 1
              topic "jobs"
              parameter apiKey = secret 'k'
              source "https://source.test"

              journey job {
                post "/jobs" {
                  accept 201
                  next jobId = jq '.id'
                }
                get "/jobs/${jobId}/ready?key=${apiKey}" {
                  next ready = jq '.ready'
                }
                items jq '.summary[]' key jq '.id' {
                  store summary
                }
              }
            }
            """;

    // the hand-over's answer, which came from a URL with a secret in it and through a pre-signed URL at another
    // origin, is kept and given back to a run that goes on from it with neither: no message of the stream or of its
    // page topic holds the secret, the pre-signed URL or its path
    @Test
    @Timeout(60)
    void theKeptAnswerHoldsNoSecretAndNoUrlOfAnotherOriginWhole() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.settings().secrets(directory, Map.of("k", KEY)).bindOrigins("k", "https://source.test")
                    .mapping(OTHER + "=" + engineCase.sourceUrl() + "/other");
            engineCase.source().script(request -> switch (request.path()) {
                case "/jobs" -> Answer.json(201, "{\"id\": \"j1\"}");
                case "/jobs/j1/ready" -> Answer.text(302, "");
                default -> Answer.json("{\"ready\": true, \"summary\": [{\"id\": \"s-j1\"}]}");
            });
            engineCase.source().answerHeaders(request -> "/jobs/j1/ready".equals(request.path())
                    ? Map.of("Location", OTHER + "/download/j1?sig=" + SIGNED) : Map.of());
            Ending stopped = engineCase.run(KEYED, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    "s-j1"));
            assertEquals(RunStatus.FAILED, stopped.status());
            int sent = engineCase.source().lines().size();

            Ending resumed = engineCase.run(KEYED);
            assertEquals(RunStatus.COMPLETED, resumed.status(), resumed.causes()::toString);
            assertEquals(List.of(), since(engineCase, sent), "a run after the hand-over sends nothing");
            assertEquals("s-j1", positions(engineCase));
            for (String text : everything(engineCase)) {
                assertFalse(text.contains(KEY), text);
                assertFalse(text.contains(SIGNED), text);
                assertFalse(text.contains("/download/j1"), text);
            }
        }
    }

    // the answer the hand-over keeps holds no header sent and of the answer's headers only its validators; a run that
    // goes on from it gives its steps the fetch as an undisturbed run does, but those headers: a store of it writes
    // the manifest an undisturbed run writes, its duration the kept one's
    @Test
    @Timeout(60)
    void theKeptAnswerHasNoHeaderButItsValidatorsAndGivesTheStepsItsFetch() throws Exception {
        ObjectNode undisturbed;
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            source.headers(engineCase);
            engineCase.run(JOB.formatted("")).assertCompleted();
            undisturbed = manifest(engineCase, TOPIC, "s-j1", "summary");
        }
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            source.headers(engineCase);
            Ending stopped = engineCase.run(JOB.formatted(""), RefusingContentStore.refusingFrom(engineCase.store(),
                    TOPIC, "s-j1"));
            assertEquals(RunStatus.FAILED, stopped.status());
            engineCase.run(JOB.formatted("")).assertCompleted();
            assertEquals(1, source.jobs.get());

            ObjectNode kept = manifest(engineCase, TOPIC + "-pages", "journey", "answer");
            assertEquals(List.of(), names(kept.path("http-info").path("request-headers")), kept::toString);
            assertEquals(List.of("etag"), names(kept.path("http-info").path("response-headers")), kept::toString);
            assertEquals("\"v1\"", kept.path("metadata").path("etag").asText(), kept::toString);
            for (String text : everything(engineCase)) {
                assertFalse(text.contains("cookie-123"), text);
            }

            ObjectNode resumed = manifest(engineCase, TOPIC, "s-j1", "summary");
            assertTrue(resumed.path("metadata").path("request-duration-nano-time").asLong() > 0, resumed::toString);
            assertEquals(kept.path("metadata").path("request-duration-nano-time"),
                    resumed.path("metadata").path("request-duration-nano-time"));
            assertEquals(List.of("etag"), names(resumed.path("http-info").path("response-headers")));
            assertEquals(withoutHeadersAndDuration(undisturbed), withoutHeadersAndDuration(resumed));
        }
    }

    static List<String> names(JsonNode headers) {
        List<String> names = new ArrayList<>();
        headers.fieldNames().forEachRemaining(names::add);
        return names;
    }

    static ObjectNode withoutHeadersAndDuration(ObjectNode manifest) {
        ObjectNode copy = manifest.deepCopy();
        ((ObjectNode) copy.get("metadata")).remove("request-duration-nano-time");
        ((ObjectNode) copy.get("http-info")).remove(List.of("request-headers", "response-headers"));
        return copy;
    }

    // an extract job: made in the journey, read by a feed of its batches; a job the source no longer has answers 410
    static final String EXPIRING = """
            specification EXPIRING "a job that expires" {
              uses api 1, journey 1, jq 1
              topic "jobs"
              source "https://source.test"

              journey job {
                post "/jobs" {
                  accept 201
                  next jobId = jq '.id'
                }
                restart when status 410
                call batches(jobId)
              }

              feed batches(jobId) "/jobs/${jobId}/batches/${batch}" {
                start batch = 0
                items jq '.items[]' key jq '.id' {
                  store entry
                }
                next batch = jq '.next'
              }
            }
            """;

    // a run stopped in the feed after the hand-over, whose job then expires: the run that goes on from the hand-over
    // sends none of the journey's requests, and the first request of its steps, answered 410, starts the journey
    // over once, in a new pass: a new job, whose feed writes what the stopped one did not
    @Test
    @Timeout(60)
    void aJobThatExpiredAfterTheHandOverStartsTheJourneyOver() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            Ending stopped = engineCase.run(EXPIRING, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    "b"));
            assertEquals(RunStatus.FAILED, stopped.status());
            assertEquals("a", positions(engineCase));
            source.gone.addAll(List.of("/jobs/j1/batches/0", "/jobs/j1/batches/1"));
            int sent = engineCase.source().lines().size();

            Ending resumed = engineCase.run(EXPIRING);
            assertEquals(RunStatus.COMPLETED, resumed.status(), resumed.causes()::toString);
            assertEquals(List.of("GET /jobs/j1/batches/0", "POST /jobs", "GET /jobs/j2/batches/0",
                    "GET /jobs/j2/batches/1"), since(engineCase, sent));
            assertEquals(2, source.jobs.get());
            assertEquals("a b c", positions(engineCase));
            List<String> records = journeyRecords(engineCase);
            assertEquals(List.of("start 0 handedOver", "restart -1", "restart 0 handedOver",
                    "restart 0 handedOver ended"), records);
        }
    }

    // an export job: made in the journey, its file read by a list
    static final String EXPORT = """
            specification EXPORT "an export job" {
              uses api 1, journey 1, jq 1
              topic "jobs"
              source "https://source.test"

              journey export {
                post "/exports" {
                  accept 202
                  next exportId = jq '.id'
                }
                get "/exports/${exportId}" {
                  next file = jq '.file'
                }
                restart when status 404
                call orders(file = file)
              }

              get orders(file) "${file}" {
                items json-items key jq '.id' {
                  store order
                }
              }
            }
            """;

    static final int ORDERS = 40;
    static final int STOPPED_AFTER = 30;

    // the export source: each post a new job, whose file holds the same orders; the jobs made so far can expire
    static final class Exports {
        final AtomicInteger jobs = new AtomicInteger();
        final AtomicInteger expired = new AtomicInteger();

        void expire() {
            expired.set(jobs.get());
        }

        Answer answer(Received request) {
            String path = request.path();
            if ("/exports".equals(path)) {
                return Answer.json(202, "{\"id\": \"E-" + jobs.incrementAndGet() + "\"}");
            }
            String[] parts = path.split("/");
            int job = Integer.parseInt(parts[2].substring(2));
            if (job > jobs.get() || job <= expired.get()) {
                return Answer.json(404, "{}");
            }
            if (parts.length == 3) {
                return Answer.json("{\"id\": \"E-" + job + "\", \"file\": \"/exports/E-" + job + "/orders.json\"}");
            }
            List<String> orders = new ArrayList<>();
            for (int n = 1; n <= ORDERS; n++) {
                orders.add("{\"id\": \"A-" + (1000 + n) + "\"}");
            }
            return Answer.json("[\n" + String.join(",\n", orders) + "\n]");
        }
    }

    // a reader of a topic in the same process as the runs, as the server's dump of a topic to files is: it receives
    // the topic's messages from its start through a consumer of its own, and is behind: it holds after a number of
    // them until it is closed
    static final class Dump implements AutoCloseable {
        final List<String> received = new CopyOnWriteArrayList<>();
        final CountDownLatch closed = new CountDownLatch(1);
        final Thread thread;

        Dump(ContentStore store, String topic, int holdsAfter) {
            thread = Thread.ofVirtual().start(() -> {
                try (ContentStreamConsumer consumer = store.contentStream().consumer(topic)) {
                    while (received.size() < holdsAfter) {
                        ContentStreamBuffer message = consumer.receive(1, TimeUnit.SECONDS);
                        if (message != null) {
                            received.add(message.position());
                        }
                    }
                    closed.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (ClosedContentStreamException _) {
                    // its consumer was closed under it
                }
            });
        }

        // waits until it holds
        void awaitHolding(int count) throws InterruptedException {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (received.size() < count && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            assertEquals(count, received.size(), "the dump has read as far as it holds");
        }

        @Override
        public void close() {
            closed.countDown();
            try {
                thread.join();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    // a run stopped by the task's limit after the hand-over, whose job is then gone: the run that goes on from the
    // hand-over is refused the job's file, starts the journey over with a new job and replaces the pass the stopped
    // run did not end, writing each order that pass did not write, once and in order (#313). The topic holds two
    // passes that ended before or none, and a dump of the topic, behind it, reads it meanwhile or none does
    @ParameterizedTest
    @CsvSource({"0, false", "2, false", "0, true", "2, true"})
    @Timeout(60)
    void aJobGoneAfterALimitedRunStartsOverAndWritesEachPositionOnce(int endedBefore, boolean dumped)
            throws Exception {
        List<Message> reference;
        try (EngineCase engineCase = EngineCase.of()) {
            engineCase.source().script(new Exports()::answer);
            engineCase.run(EXPORT).assertCompleted();
            reference = engineCase.messages(TOPIC);
        }
        assertEquals(ORDERS, reference.size());
        try (EngineCase engineCase = EngineCase.of()) {
            Exports source = new Exports();
            engineCase.source().script(source::answer);
            for (int n = 0; n < endedBefore; n++) {
                engineCase.run(EXPORT).assertCompleted();
            }
            int before = endedBefore * ORDERS;
            engineCase.limit(STOPPED_AFTER);
            engineCase.run(EXPORT);
            List<Message> stopped = engineCase.messages(TOPIC);
            assertEquals(before + STOPPED_AFTER, stopped.size());

            source.expire();
            engineCase.noLimit();
            int sent = engineCase.source().lines().size();
            Ending resumed;
            if (dumped) {
                try (Dump dump = new Dump(engineCase.store(), TOPIC, 10)) {
                    dump.awaitHolding(10);
                    resumed = engineCase.run(EXPORT);
                }
            } else {
                resumed = engineCase.run(EXPORT);
            }
            assertEquals(RunStatus.COMPLETED, resumed.status(), resumed.causes()::toString);
            String gone = "E-" + (endedBefore + 1);
            String made = "E-" + (endedBefore + 2);
            assertEquals(List.of("GET /exports/" + gone + "/orders.json", "POST /exports", "GET /exports/" + made,
                    "GET /exports/" + made + "/orders.json"), since(engineCase, sent));
            List<Message> written = engineCase.messages(TOPIC);
            assertEquals(List.of(), StreamGuarantees.broken(reference, stopped.subList(before, stopped.size()),
                    written.subList(before, written.size())));
        }
    }

    // the same for a feed: a run stopped by the task's limit in the feed after the hand-over, whose job then expires,
    // while a dump of the topic, behind it, reads it: the new job's feed replaces the pass the stopped run did not end
    // and writes what that pass did not, each position once and in order (#313)
    @Test
    @Timeout(60)
    void aJobThatExpiredWhileTheTopicIsDumpedWritesEachPositionOfItsFeedOnce() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            engineCase.limit(2);
            engineCase.run(EXPIRING);
            assertEquals("a b", positions(engineCase));
            source.gone.addAll(List.of("/jobs/j1/batches/0", "/jobs/j1/batches/1"));
            engineCase.noLimit();

            Ending resumed;
            try (Dump dump = new Dump(engineCase.store(), TOPIC, 1)) {
                dump.awaitHolding(1);
                resumed = engineCase.run(EXPIRING);
            }
            assertEquals(RunStatus.COMPLETED, resumed.status(), resumed.causes()::toString);
            assertEquals(2, source.jobs.get());
            assertEquals("a b c", positions(engineCase));
        }
    }

    // a job that expires again after the journey started over fails the run: it starts over once
    @Test
    @Timeout(60)
    void aJobThatExpiresAgainFailsTheRun() throws Exception {
        try (EngineCase engineCase = EngineCase.of()) {
            Source source = scripted(engineCase);
            Ending stopped = engineCase.run(EXPIRING, RefusingContentStore.refusingFrom(engineCase.store(), TOPIC,
                    "b"));
            assertEquals(RunStatus.FAILED, stopped.status());
            source.gone.addAll(List.of("/jobs/j1/batches/0", "/jobs/j1/batches/1"));
            source.gone.addAll(List.of("/jobs/j2/batches/0", "/jobs/j2/batches/1"));

            Ending resumed = engineCase.run(EXPIRING);
            assertEquals(RunStatus.FAILED, resumed.status());
            assertEquals(2, source.jobs.get(), "the journey starts over once");
        }
    }
}
