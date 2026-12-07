package io.descoped.dc.samples.enhetsregisteret;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.executor.Worker;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.observer.EngineObservers;
import io.descoped.dc.samples.ExampleSpecifications;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * Row L5 of the host limiter plan: a soak run of the limiter against a real host, Brreg's public Enhetsregisteret, so
 * that its defaults (the cuts, the latency rule, the cool-down, the baseline's measure) are seen on a host dc does not
 * script. A feed of the units, twenty a page, whose every unit is fetched by its own link, for a bounded time
 * (soak.duration, PT20M, at most PT30M; -Dsoak.duration=PT2M for a short run), then stopped. The text declares low
 * caps, as Brreg is a public service: at most 4 at once, at most 5 a second, and the limiter learns from 1 at once.
 * The run reads ahead two pages, and has more places than the caps, so the limiter has room to decide.
 *
 * Every decision of the limiter is written to target/limits-soak/<host>.jsonl (LimitsRecord): one line per window
 * that ended, change of the limit, pause, block and refused retry, and a last line with how the run ended. live.yml
 * keeps the directory, to be read by hand. What the test asserts is only what a real host cannot make flaky: the run
 * ends by its stop, or completes, and no block (a block of Brreg fails the test, and the record shows why); the limit
 * never passes the declared caps, nor the spacing the rate's; every place taken is given back. Never a latency, nor how
 * high the limit climbed.
 *
 * Here, not in core: it runs a text against a real host as the other Enhetsregisteret samples do, with their live
 * profile and their place in live.yml; core's tests run on the scripted source only.
 */
class HostLimiterSoakTest {

    static final String HOST = "data.brreg.no";
    static final int AT_ONCE = 4;
    static final Duration SPACING = Duration.ofMillis(200);
    static final Duration LONGEST = Duration.ofMinutes(30);
    static final Path RECORD = Path.of("target", "limits-soak");

    static final String TEXT = """
            specification ENHETSREGISTERET-SOAK "Soak the host limiter on Enhetsregisteret" {
              uses api 1, jq 1
              topic "enhetsregister-soak"

              source "https://data.brreg.no/enhetsregisteret/api" {
                header accept = "application/json"
                limits {
                  at most 4 at once
                  at most 5 per second
                  start with 1 at once
                }
              }

              feed enheter "/enheter/?page=${page}&size=20" {
                start page = 0
                items jq '._embedded.enheter[]' key jq '.organisasjonsnummer' {
                  call enhet(url = jq '._links.self.href')
                }
                next page = jq '.page.number' + 1
              }

              get enhet(url) "${url}" {
                store enhet
              }
            }
            """;

    static Duration duration() {
        Duration duration = Duration.parse(System.getProperty("soak.duration", "PT20M"));
        if (duration.isNegative() || duration.isZero() || duration.compareTo(LONGEST) > 0) {
            throw new IllegalArgumentException("soak.duration is a time above zero and at most " + LONGEST);
        }
        return duration;
    }

    @Tag("live")
    @Test
    @Timeout(value = 40, unit = TimeUnit.MINUTES)
    void thatTheLimiterHoldsOnARealHost() throws Exception {
        Duration duration = duration();
        Worker worker = Worker.newBuilder()
                .specification(ExampleSpecifications.read("enhetsregisteret-soak.dc", TEXT))
                .configuration(Map.of(
                        "data.collector.worker.threads", "8",
                        "data.collector.http.client.timeout.seconds", "30",
                        "data.collector.http.request.timeout.seconds", "30"))
                .readAhead(40)
                // the JVM's limiters, which the test reads after the run
                .shareHostLimits()
                .build();
        AtomicReference<String> status = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        EngineObserver ending = new EngineObserver() {
            @Override
            public void runEnded(WorkerEvent ended, String how, Instant at, Throwable thrown) {
                if (ended.workerId().equals(worker.getWorkerId())) {
                    status.set(how);
                    failure.set(thrown);
                }
            }
        };
        Instant started = Instant.now();
        try (LimitsRecord record = new LimitsRecord(worker.getWorkerId(), RECORD)) {
            EngineObservers.instance().add(record);
            EngineObservers.instance().add(ending);
            try {
                CompletableFuture<Void> run = worker.runAsync();
                try {
                    run.get(duration.toMillis(), TimeUnit.MILLISECONDS);
                } catch (TimeoutException _) {
                    worker.terminate();
                    try {
                        run.get(2, TimeUnit.MINUTES);
                    } catch (ExecutionException _) {
                        // stopped: how it ended is the run's status
                    } catch (TimeoutException stuck) {
                        throw new AssertionError("the run did not stop within 2 minutes of its terminate", stuck);
                    }
                } catch (ExecutionException _) {
                    // ended before its time: how is the run's status
                }
            } finally {
                EngineObservers.instance().remove(ending);
                EngineObservers.instance().remove(record);
                record.ended(HOST, String.valueOf(status.get()), Duration.between(started, Instant.now()));
            }

            assertEquals(List.of(), record.blocks, "the host blocked dc; the record shows why");
            assertTrue("CANCELED".equals(status.get()) || "COMPLETED".equals(status.get()),
                    () -> "the run ends by its stop, or completes: " + status.get() + ", " + failure.get());
            assertFalse(record.windows.isEmpty(), "the limiter ended windows");
            for (LimitWindow window : record.windows) {
                assertTrue(window.limit() <= AT_ONCE && window.next() <= AT_ONCE && window.inUse() <= AT_ONCE,
                        () -> "within at most 4 at once: " + window);
                assertTrue(window.spacing().compareTo(SPACING) >= 0, () -> "within 5 per second: " + window);
            }
            for (int limit : record.limits) {
                assertTrue(limit >= 1 && limit <= AT_ONCE, () -> "within at most 4 at once: " + record.limits);
            }
            HostLimiters limiters = HostLimiters.shared();
            assertEquals(0, limiters.openPasses(), "every place taken is given back");
            assertEquals(List.of(), limiters.hosts().stream().filter(host -> host.runs() > 0).toList(),
                    "the run left its hosts");
        }
    }
}
