package io.descoped.dc.collectors.brreg.limits;

import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.testkit.BuiltWorker;
import io.descoped.dc.testkit.Ending;
import io.descoped.dc.testkit.Run;
import io.descoped.dc.testkit.RunStatus;
import io.descoped.dc.testkit.SpecificationCase;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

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
 * Every decision of the limiter is written to target/limits-soak/<host>.jsonl (LimitsRecord, heard through the
 * engine observer this module provides, LimitsObserver): one line per window that ended, change of the limit, pause,
 * block and refused retry, and a last line with how the run ended. live.yml keeps the directory, to be read by hand.
 * What the test asserts is only what a real host cannot make flaky: the run ends by its stop, or completes, and no
 * block (a block of Brreg fails the test, and the record shows why); the limit never passes the declared caps, nor the
 * spacing the rate's; every request the run sent ended, answered or failed. Never a latency, nor how high the limit
 * climbed.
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
        try (SpecificationCase engineCase = SpecificationCase.open().allowRealRequests().readAhead(40)
                .configure("data.collector.worker.threads", "8")
                .configure("data.collector.http.client.timeout.seconds", "30")
                .configure("data.collector.http.request.timeout.seconds", "30")) {
            BuiltWorker worker = engineCase.build(TEXT);
            Instant started = Instant.now();
            try (LimitsRecord soak = new LimitsRecord(worker.id(), RECORD)) {
                Ending ending = null;
                LimitsObserver.follow(soak);
                try {
                    Run run = engineCase.start(worker);
                    run.thread().join(duration.toMillis());
                    if (run.thread().isAlive()) {
                        run.stop();
                        run.thread().join(Duration.ofMinutes(2).toMillis());
                        assertFalse(run.thread().isAlive(), "the run stops within 2 minutes of its stop");
                    }
                    ending = run.awaitEnd();
                    SpecificationCase.await(() -> soak.inFlight.get() == 0, "every request the run sent ends");
                } finally {
                    LimitsObserver.follow(null);
                    soak.ended(HOST, ending == null ? "not ended" : String.valueOf(ending.status()),
                            Duration.between(started, Instant.now()));
                }
                Ending ended = ending;

                assertEquals(List.of(), soak.blocks, "the host blocked dc; the record shows why");
                assertTrue(ended.status() == RunStatus.CANCELED || ended.status() == RunStatus.COMPLETED,
                        () -> "the run ends by its stop, or completes: " + ended.status() + ", " + ended.causes());
                assertFalse(soak.windows.isEmpty(), "the limiter ended windows");
                for (LimitWindow window : soak.windows) {
                    assertTrue(window.limit() <= AT_ONCE && window.next() <= AT_ONCE && window.inUse() <= AT_ONCE,
                            () -> "within at most 4 at once: " + window);
                    assertTrue(window.spacing().compareTo(SPACING) >= 0, () -> "within 5 per second: " + window);
                }
                for (int limit : soak.limits) {
                    assertTrue(limit >= 1 && limit <= AT_ONCE, () -> "within at most 4 at once: " + soak.limits);
                }
            }
        }
    }
}
