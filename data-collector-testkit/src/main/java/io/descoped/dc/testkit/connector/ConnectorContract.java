package io.descoped.dc.testkit.connector;

import io.descoped.dc.api.connector.ConnectorProvider;
import io.descoped.dc.testkit.content.RefusingContentStore;
import io.descoped.dc.testkit.log.CapturedLog;
import io.descoped.dc.testkit.simulator.OAuthIssuer;
import io.descoped.dc.testkit.simulator.ScriptedSource;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Message;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.Run;
import io.descoped.dc.testkit.SpecificationCase;
import io.descoped.dc.testkit.StreamGuarantees;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract of a connector's run: what every connector's tests hold, by extending this class with the hooks it
 * fills, so that every connector behaves the same when dc runs it. It runs the connector's text on dc's engine through
 * the test kit ({@link SpecificationCase}), against a source the test answers at {@link SpecificationCase#ORIGIN}, and
 * asserts only what a caller of dc sees: the stream, its page topic, the requests and the logs.
 * <ul>
 * <li>A run nothing disturbed sends each request once: a place that repeats a position of the pass
 * ({@code StreamSlot.repeated()}) fetches nothing again.</li>
 * <li>A run stopped anywhere, by a publish the store refuses, and the run after it write each position once: the
 * stream of one run nothing disturbed ({@link StreamGuarantees}).</li>
 * <li>A run stopped when asked ends, and the run after it completes the stream.</li>
 * <li>The stream is the same on one place of the run and on four.</li>
 * <li>A later pass writes what the source changed, and none of the positions an earlier pass wrote; a pass with
 * nothing changed writes nothing.</li>
 * <li>No value of the settings the text reads is in a position, in the page topic or in a line the connector or dc
 * logs: also where a request carries one in its URL or a header, which the source answers {@code 503} once, so dc logs
 * the request's URL as it sends it again.</li>
 * <li>No token of a login the text declares ({@link #logins()}), the block's or one a slot of the kind {@code login}
 * names, is in a position, in the topic or its page topic (the manifests among them) or in a line logged.</li>
 * </ul>
 * The connector is on the path of the tests, registered as a deployment registers it. A connector that cannot meet a
 * point says so through a hook ({@link #incremental()}); no test is skipped.
 */
public abstract class ConnectorContract {

    // the places the stream must be the same on
    private static final int[] PLACES = {1, 4};
    // the most stops tried, spread over the stream
    private static final int MOST_STOPS = 12;

    /**
     * Creates the contract, for a connector's test class to extend.
     */
    protected ConnectorContract() {
        // the hooks give what the tests need
    }

    /**
     * The connector under test.
     *
     * @return the provider
     */
    protected abstract ConnectorProvider provider();

    /**
     * The text of a specification with one function of the connector, whose source is
     * {@link SpecificationCase#ORIGIN}, and which writes at least two entries on the source as {@link #layOut()} lays
     * it out.
     *
     * @return the text
     */
    protected abstract String text();

    /**
     * Lays the source out anew, as it is before the first pass: each test calls it before its first run.
     */
    protected abstract void layOut();

    /**
     * The source's answer to a request.
     *
     * @param request the request
     * @return the answer
     */
    protected abstract ScriptedSource.Answer answer(ScriptedSource.Received request);

    /**
     * Changes the source after a pass, so that the next pass has something to write.
     */
    protected abstract void change();

    /**
     * The headers of the source's answer to a request, besides its content type, such as the {@code Location} of a
     * redirect.
     *
     * @param request the request
     * @return the headers; none by default
     */
    protected Map<String, String> answerHeaders(ScriptedSource.Received request) {
        return Map.of();
    }

    /**
     * The origins besides {@link SpecificationCase#ORIGIN} that the source answers at, such as the host a download is
     * redirected to, which dc follows.
     *
     * @return the origins; none by default
     */
    protected List<String> origins() {
        return List.of();
    }

    /**
     * A login the text declares, as the contract serves it: an {@code oauth} login by the client credentials grant,
     * whose client secret the worker's secrets provider holds by its name, bound to the login's issuer, which the
     * case's source serves on the issuer's origin.
     *
     * @param secret the name of the client secret, which the text's {@code client secret "..."} names
     * @param value  the client secret
     * @param issuer the issuer, which knows the client and the secret
     */
    protected record Login(String secret, String value, OAuthIssuer issuer) {

        /**
         * Creates the login.
         *
         * @param secret the name of the client secret
         * @param value  the client secret
         * @param issuer the issuer
         * @throws NullPointerException if a part is {@code null}
         */
        public Login {
            Objects.requireNonNull(secret, "secret");
            Objects.requireNonNull(value, "value");
            Objects.requireNonNull(issuer, "issuer");
        }
    }

    /**
     * The logins the text declares, which the case serves: the login of the connector's block, and each one a slot of
     * the kind {@code login} names. Each issuer is served on its own origin, before {@link #answer}; two issuers have
     * different paths ({@link OAuthIssuer}). It gives the same issuers until {@link #layOut()} makes them anew.
     *
     * @return the logins; none by default
     */
    protected List<Login> logins() {
        return List.of();
    }

    /**
     * The configuration keys the text reads, with their values: none may be seen in a position, in the page topic or
     * in a line logged.
     *
     * @return the keys and values; none by default
     */
    protected Map<String, String> settings() {
        return Map.of();
    }

    /**
     * Whether a later pass writes only what the source changed. A connector whose source cannot tell what changed
     * says so here: its later passes are held only to each position once in the pass.
     *
     * @return whether it does; {@code true} by default
     */
    protected boolean incremental() {
        return true;
    }

    /**
     * The loggers whose lines are read for a value: every line they log, at every level.
     *
     * @return the names of the loggers: the package of the provider and dc's engine by default
     */
    protected List<String> loggers() {
        return List.of(provider().getClass().getPackageName(), "io.descoped.dc.core.engine");
    }

    // the files of the logins' client secrets, which JUnit deletes after each test
    @TempDir
    Path secrets;

    // a case on a source laid out anew, which serves the logins' issuers
    private SpecificationCase fresh() {
        layOut();
        SpecificationCase specificationCase = SpecificationCase.open();
        settings().forEach(specificationCase::configure);
        origins().forEach(specificationCase::scripted);
        List<Login> logins = logins();
        if (!logins.isEmpty()) {
            Map<String, String> values = new LinkedHashMap<>();
            logins.forEach(login -> values.put(login.secret(), login.value()));
            specificationCase.secrets(secrets, values);
            for (Login login : logins) {
                specificationCase.scripted(login.issuer().origin());
                specificationCase.bindIssuers(login.secret(), login.issuer().issuer());
            }
        }
        specificationCase.source().script(this::served);
        specificationCase.source().answerHeaders(this::servedHeaders);
        return specificationCase;
    }

    // the answer of a login's issuer, or of the source
    private ScriptedSource.Answer served(ScriptedSource.Received request) {
        for (Login login : logins()) {
            if (login.issuer().serves(request)) {
                return login.issuer().answer(request);
            }
        }
        return answer(request);
    }

    private Map<String, String> servedHeaders(ScriptedSource.Received request) {
        for (Login login : logins()) {
            if (login.issuer().serves(request)) {
                return login.issuer().headers(request);
            }
        }
        return answerHeaders(request);
    }

    private String topic() {
        return SpecificationCase.read(text()).topic().text();
    }

    // the stream of one run nothing disturbed
    private List<Message> reference() throws InterruptedException {
        try (SpecificationCase specificationCase = fresh()) {
            specificationCase.run(text()).assertCompleted();
            List<Message> messages = specificationCase.messages(topic());
            assertTrue(messages.size() >= 2, "the text writes two entries at least: " + messages.size());
            List<String> again = specificationCase.source().requests().stream()
                    .filter(request -> request.repeat() > 0).map(ScriptedSource.Received::line).toList();
            assertEquals(List.of(), again, "a run nothing disturbed sends each request once");
            return messages;
        }
    }

    @Test
    void aRunStoppedAnywhereAndTheRunAfterWriteEachPositionOnce() throws InterruptedException {
        List<Message> reference = reference();
        Set<Integer> stops = new TreeSet<>();
        for (int i = 0; i < MOST_STOPS; i++) {
            stops.add(i * (reference.size() - 1) / (MOST_STOPS - 1));
        }
        for (int stop : stops) {
            String position = reference.get(stop).position();
            try (SpecificationCase specificationCase = fresh()) {
                Ending refused = specificationCase.run(text(), RefusingContentStore.refusingFrom(
                        specificationCase.store(), topic(), position));
                assertEquals(RunStatus.FAILED, refused.status(), "the run fails where the store refuses " + position);
                List<Message> interrupted = specificationCase.messages(topic());
                specificationCase.run(text()).assertCompleted();
                assertEquals(List.of(), StreamGuarantees.broken(reference, interrupted,
                        specificationCase.messages(topic())), "stopped at " + position);
            }
        }
    }

    @Test
    void aRunStoppedWhenAskedEndsAndTheRunAfterCompletesTheStream() throws InterruptedException {
        List<Message> reference = reference();
        try (SpecificationCase specificationCase = fresh()) {
            Run run = specificationCase.start(text());
            SpecificationCase.await(() -> run.hasEnded() || !positions(specificationCase).isEmpty(),
                    "the run writes its first entry");
            run.stop();
            Ending stopped = run.awaitEnd();
            assertTrue(stopped.isStopped() || stopped.status() == RunStatus.COMPLETED, stopped.toString());
            List<Message> interrupted = specificationCase.messages(topic());
            specificationCase.run(text()).assertCompleted();
            assertEquals(List.of(), StreamGuarantees.broken(reference, interrupted,
                    specificationCase.messages(topic())));
        }
    }

    private List<String> positions(SpecificationCase specificationCase) {
        try {
            return specificationCase.positions(topic());
        } catch (InterruptedException _) {
            Thread.currentThread().interrupt();
            return List.of();
        }
    }

    @Test
    void theStreamIsTheSameOnOnePlaceAndOnFour() throws InterruptedException {
        List<List<Message>> streams = new ArrayList<>();
        for (int places : PLACES) {
            try (SpecificationCase specificationCase = fresh()) {
                specificationCase.configure("data.collector.worker.threads", String.valueOf(places));
                specificationCase.run(text()).assertCompleted();
                streams.add(specificationCase.messages(topic()));
            }
        }
        // the stream on four places is the stream on one, as a resume that wrote it whole would be
        assertEquals(List.of(), StreamGuarantees.broken(streams.getFirst(), List.of(), streams.getLast()),
                "the stream on one place and on four");
    }

    @Test
    void aLaterPassWritesWhatChanged() throws InterruptedException {
        try (SpecificationCase specificationCase = fresh()) {
            specificationCase.run(text()).assertCompleted();
            List<String> first = specificationCase.positions(topic());
            change();
            specificationCase.run(text()).assertCompleted();
            List<String> all = specificationCase.positions(topic());
            List<String> second = all.subList(first.size(), all.size());
            assertEquals(second.size(), new HashSet<>(second).size(), "the second pass writes each position once: "
                    + second);
            if (incremental()) {
                assertFalse(second.isEmpty(), "the second pass writes what the source changed");
                assertTrue(second.stream().noneMatch(first::contains), "the second pass writes no position of the"
                        + " first: " + second);
                specificationCase.run(text()).assertCompleted();
                assertEquals(all, specificationCase.positions(topic()), "a pass with nothing changed writes nothing");
            }
        }
    }

    @Test
    void noValueOfASettingIsInAPositionThePageTopicOrALog() throws InterruptedException {
        Map<String, String> settings = settings();
        try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new));
             SpecificationCase specificationCase = fresh()) {
            // the first request that carries a value of a setting is answered 503 once, and dc logs its URL
            AtomicReference<ScriptedSource.Received> busy = new AtomicReference<>();
            specificationCase.source().script(request -> {
                if (request.repeat() == 0 && carries(request, settings.values())
                        && busy.compareAndSet(null, request)) {
                    return ScriptedSource.Answer.json(503, "{\"error\": \"busy\"}");
                }
                return served(request);
            });
            specificationCase.source().answerHeaders(request -> request == busy.get()
                    ? Map.of("Retry-After", "0") : servedHeaders(request));
            specificationCase.run(text()).assertCompleted();
            change();
            specificationCase.run(text()).assertCompleted();
            List<String> seen = new ArrayList<>(specificationCase.positions(topic()));
            for (Message written : specificationCase.messages(topic() + "-pages")) {
                seen.add(written.position());
                written.contents().values().forEach(bytes -> seen.add(new String(bytes, StandardCharsets.UTF_8)));
            }
            seen.addAll(log.lines());
            for (Map.Entry<String, String> setting : settings.entrySet()) {
                assertTrue(seen.stream().noneMatch(text -> text.contains(setting.getValue())), "the value of "
                        + setting.getKey() + " is in no position, record of the page topic or log line");
            }
        }
    }

    @Test
    void noTokenOfALoginIsInTheStreamThePageTopicOrALog() throws InterruptedException {
        try (CapturedLog log = CapturedLog.open(loggers().toArray(String[]::new));
             SpecificationCase specificationCase = fresh()) {
            if (logins().isEmpty()) {
                // a text without logins has no token to look for; the logins are known once the source is laid out
                return;
            }
            specificationCase.run(text()).assertCompleted();
            change();
            specificationCase.run(text()).assertCompleted();
            List<String> seen = new ArrayList<>();
            for (String topic : List.of(topic(), topic() + "-pages")) {
                for (Message written : specificationCase.messages(topic)) {
                    seen.add(written.position());
                    written.contents().values().forEach(bytes -> seen.add(new String(bytes,
                            StandardCharsets.UTF_8)));
                }
            }
            seen.addAll(log.lines());
            for (Login login : logins()) {
                assertFalse(login.issuer().tokens().isEmpty(), () -> "the login of " + login.issuer().issuer()
                        + " gave a token: the text uses it");
                for (String token : login.issuer().tokens()) {
                    assertTrue(seen.stream().noneMatch(text -> text.contains(token)), "a token of "
                            + login.issuer().issuer() + " is in no position, message or log line");
                }
                assertTrue(seen.stream().noneMatch(text -> text.contains(login.value())), "the client secret "
                        + login.secret() + " is in no position, message or log line");
            }
        }
    }

    // whether a request carries one of the values in its target or a header
    private static boolean carries(ScriptedSource.Received request, Collection<String> values) {
        for (String value : values) {
            if (request.target().contains(value) || request.headers().values().stream().flatMap(List::stream)
                    .anyMatch(header -> header.contains(value))) {
                return true;
            }
        }
        return false;
    }
}
