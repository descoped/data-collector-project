package io.descoped.dc.core;

import io.descoped.dc.api.limits.Budget;
import io.descoped.dc.api.limits.HostStateStore;
import io.descoped.dc.api.limits.StoredHost;
import io.descoped.dc.core.executor.HostStatus;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.core.health.HostLimits;
import io.descoped.dc.core.limits.MemoryHostStateStore;
import io.descoped.dc.test.server.TestServer;
import io.descoped.dc.test.server.TestServerExtension;
import io.descoped.dc.test.simulator.CapacityModel;
import io.descoped.dc.testkit.simulator.ScriptedSource.Answer;
import io.descoped.dc.testkit.Ending;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;

import javax.inject.Inject;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static io.descoped.dc.core.HostLimiterTest.documents;
import static io.descoped.dc.core.HostLimiterTest.items;
import static io.descoped.dc.core.HostLimiterTest.positions;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * What the host limiter keeps of a host, from the text of a specification and the scripted source: the store is
 * released and given again, as a server that stops and starts on the same store does, and a block kept stops the next
 * run on the host at once, saying when it ends, until it is cleared; a store that fails neither fails a run nor stops
 * the limiter.
 */
@ExtendWith(TestServerExtension.class)
class HostStateFromTextTest {

    @Inject
    TestServer testServer;

    @Test
    @Timeout(120)
    void thatABlockKeptStopsTheNextRunAtOnceUntilItIsCleared() throws Exception {
        MemoryHostStateStore store = new MemoryHostStateStore();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            HostLimits.useStore(store, Duration.ofDays(7));
            engineCase.configure("data.collector.worker.threads", "2");
            engineCase.source().script(request -> switch (request.path()) {
                case "/docs/4" -> new Answer(200, "text/html", CapacityModel.CHALLENGE.getBytes(StandardCharsets.UTF_8),
                        Duration.ZERO);
                case "/items" -> Answer.json(items(10));
                default -> Answer.json("{}");
            });
            engineCase.source().answerHeaders(request -> "/docs/4".equals(request.path())
                    ? Map.of("cf-mitigated", "challenge") : Map.of());
            assertEquals(RunStatus.FAILED, engineCase.run(documents("kept-first", "", "/docs/${id}")).status());
            StoredHost kept = store.load("source.test").orElseThrow();
            assertEquals("a cf-mitigated header", kept.block().reason());

            // the server stops and starts on the same store: the limiter forgets the host in memory
            HostLimits.releaseStore(store);
            HostLimits.useStore(store, Duration.ofDays(7));
            Optional<HostStatus> shown = HostLimits.host("source.test");
            assertTrue(shown.orElseThrow().stored(), "kept, no gate");
            int sent = engineCase.source().requests().size();
            Ending refused = engineCase.run(documents("kept-second", "", "/docs/${id}"));

            assertEquals(RunStatus.FAILED, refused.status());
            assertTrue(refused.causes().stream().anyMatch(cause -> cause.matches("HostBlockedException: The host"
                    + " source\\.test blocked dc \\(a cf-mitigated header\\): its requests are not sent while the"
                    + " block holds, until \\d{4}-.*Z")), refused.causes()::toString);
            assertEquals(sent, engineCase.source().requests().size(), "no request is sent");
            // the end goes from the wall clock to the monotonic one and back, each read apart, so it may move by
            // microseconds across a whole second: the message, in whole seconds, is within two of the stored end
            Matcher told = Pattern.compile("until (\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ)")
                    .matcher(refused.causes().toString());
            assertTrue(told.find(), refused.causes()::toString);
            Duration apart = Duration.between(kept.block().until(), Instant.parse(told.group(1))).abs();
            assertTrue(apart.compareTo(Duration.ofSeconds(2)) < 0,
                    "when it ends: " + told.group(1) + ", kept " + kept.block().until());

            assertTrue(HostLimits.clearBlock("source.test"));
            engineCase.source().answerHeaders(request -> Map.of());
            engineCase.source().script(request -> "/items".equals(request.path()) ? Answer.json(items(10))
                    : Answer.json("{}"));
            Ending probed = engineCase.run(documents("kept-third", "", "/docs/${id}"));
            assertEquals(RunStatus.COMPLETED, probed.status(), probed.causes()::toString);
            assertEquals(positions(10), engineCase.positions("kept-third"));
        } finally {
            HostLimits.releaseStore(store);
        }
    }

    @Test
    @Timeout(120)
    void thatAStoreThatFailsNeitherFailsTheRunNorStopsTheLimiter() throws Exception {
        HostStateStore failing = new Failing();
        try (EngineCase engineCase = EngineCase.of(testServer)) {
            HostLimits.useStore(failing, Duration.ofDays(7));
            long before = HostLimits.store().failures();
            engineCase.source().script(request -> "/items".equals(request.path()) ? Answer.json(items(20))
                    : Answer.json("{}").after(Duration.ofMillis(5)));

            Ending ending = engineCase.run(documents("failing-store", "", "/docs/${id}"));

            assertEquals(RunStatus.COMPLETED, ending.status(), ending.causes()::toString);
            assertEquals(positions(20), engineCase.positions("failing-store"));
            assertTrue(HostLimits.store().failures() > before, "each failure is counted, and logged at WARN");
            assertEquals("failing", HostLimits.store().store());
            assertTrue(HostLimits.host("source.test").isPresent(), "the limiter goes on in memory");
        } finally {
            HostLimits.releaseStore(failing);
        }
    }

    // a store whose every read and write fails
    static final class Failing implements HostStateStore {
        @Override
        public String name() {
            return "failing";
        }

        @Override
        public Optional<StoredHost> load(String host) {
            throw new IllegalStateException("gone");
        }

        @Override
        public void save(String host, StoredHost state) {
            throw new IllegalStateException("gone");
        }

        @Override
        public boolean delete(String host) {
            throw new IllegalStateException("gone");
        }

        @Override
        public List<String> hosts() {
            throw new IllegalStateException("gone");
        }

        @Override
        public int count() {
            throw new IllegalStateException("gone");
        }

        @Override
        public int deleteStale(Instant writtenBefore, Instant now) {
            throw new IllegalStateException("gone");
        }

        @Override
        public Budget update(String key, UnaryOperator<Budget> change) {
            throw new IllegalStateException("gone");
        }

        @Override
        public Budget read(String key) {
            throw new IllegalStateException("gone");
        }

        @Override
        public void close() {
            // nothing held
        }
    }
}
