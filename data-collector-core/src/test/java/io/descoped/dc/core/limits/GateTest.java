package io.descoped.dc.core.limits;

import io.descoped.dc.api.observer.LimitWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The gate of a host, as a run's attempts meet it through RunLimits, on plain values: the order of the line, a lower
 * limit, a pause, a block, an interrupt, the caps of two runs, the retry budget, and an idle host dropped. The times
 * asserted have margins a slow machine cannot break: a wait is asserted at least as long as asked.
 */
class GateTest {

    static final String URL = "https://host.test/docs/1";
    static final String HOST = "host.test";

    static RunLimits run(HostLimiters registry, Integer atOnce) {
        return run(registry, atOnce, LimitSettings.STANDARD, new Recorded());
    }

    static RunLimits run(HostLimiters registry, Integer atOnce, LimitSettings settings, HostEvents events) {
        Map<String, HostRules> rules = atOnce == null ? Map.of()
                : Map.of(HOST, new HostRules(new Caps(atOnce, null, null, null), null, Signals.NONE));
        return RunLimits.of(registry, rules, 4, settings, events);
    }

    static HostState state(HostLimiters registry) {
        return registry.hosts().stream().filter(host -> host.host().equals(HOST)).findFirst().orElseThrow();
    }

    static void await(BooleanSupplier condition, String what) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(2));
        }
        assertTrue(condition.getAsBoolean(), what);
    }

    // an attempt on a thread of its own: it enters, notes that it started, and holds its place until it is let go
    static final class Attempt {
        final Thread thread;
        final AtomicReference<RunLimits.Pass> pass = new AtomicReference<>();
        final AtomicReference<Throwable> failure = new AtomicReference<>();

        Attempt(RunLimits limits, String name, List<String> started) {
            thread = Thread.ofVirtual().start(() -> {
                try {
                    pass.set(limits.enter(URL));
                    started.add(name);
                } catch (InterruptedException | RuntimeException e) {
                    failure.set(e);
                }
            });
        }

        void release(Answer answer) {
            RunLimits.Pass held = pass.get();
            if (answer != null) {
                held.answered(answer);
            }
            held.close();
        }
    }

    @Test
    @Timeout(30)
    void thatTheAttemptsAreServedInTheOrderTheyCame() throws Exception {
        HostLimiters registry = new HostLimiters();
        try (RunLimits limits = run(registry, 1)) {
            List<String> started = new CopyOnWriteArrayList<>();
            RunLimits.Pass first = limits.enter(URL);
            List<Attempt> line = new ArrayList<>();
            for (String name : List.of("b", "c", "d", "e")) {
                line.add(new Attempt(limits, name, started));
                int waiting = line.size();
                await(() -> state(registry).waiting() == waiting, name + " waits");
            }
            first.close();
            for (Attempt attempt : line) {
                await(() -> attempt.pass.get() != null, "the next starts");
                assertEquals(1, state(registry).inFlight(), "one at once");
                attempt.release(Answer.of(Outcome.OK, "status 200"));
            }
            assertEquals(List.of("b", "c", "d", "e"), started);
            assertEquals(0, registry.openPasses());
            assertEquals(0, limits.openPasses());
        }
    }

    @Test
    @Timeout(30)
    void thatALowerLimitGivesNoPlaceUntilTheCountIsBelowIt() throws Exception {
        HostLimiters registry = new HostLimiters();
        Recorded events = new Recorded();
        try (RunLimits wide = run(registry, 3, LimitSettings.STANDARD, events)) {
            List<RunLimits.Pass> held = new ArrayList<>();
            for (int i = 0; i < 3; i++) {
                held.add(wide.enter(URL));
            }
            try (RunLimits narrow = run(registry, 1, LimitSettings.STANDARD, events)) {
                List<String> started = new CopyOnWriteArrayList<>();
                Attempt waiting = new Attempt(narrow, "waiting", started);
                await(() -> state(registry).waiting() == 1, "it waits");
                assertEquals(1, state(registry).limit(), "the strictest caps of the runs");
                held.get(0).close();
                held.get(1).close();
                Thread.sleep(100);
                assertEquals(List.of(), started, "one in flight is not below a limit of one");
                held.get(2).close();
                await(() -> started.equals(List.of("waiting")), "below the limit, it starts");
                waiting.release(null);
            }
            assertEquals(0, registry.openPasses());
            assertEquals(List.of(), events.limits, "the caps of the runs change the limit, and are no cut of the host");
        }
    }

    @Test
    @Timeout(30)
    void thatAPauseStopsEveryStartUntilItsTime() throws Exception {
        HostLimiters registry = new HostLimiters();
        Recorded events = new Recorded();
        try (RunLimits limits = run(registry, 4, LimitSettings.STANDARD, events)) {
            RunLimits.Pass busy = limits.enter(URL);
            busy.answered(new Answer(Outcome.BUSY_TOLD, Optional.of(Duration.ofMillis(400)), "status 429 with Retry-After"));
            long told = System.nanoTime();
            busy.close();
            assertTrue(state(registry).pause().toMillis() > 300, state(registry).toString());
            try (RunLimits.Pass next = limits.enter(URL)) {
                long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - told);
                assertTrue(waited >= 390, "no start within the pause: " + waited);
                next.answered(Answer.of(Outcome.OK, "status 200"));
            }
            assertEquals(List.of("paused: status 429 with Retry-After"), events.paused);
            assertEquals(List.of("4 -> 2: status 429 with Retry-After"), events.limits, "and the limit halved");
        }
    }

    @Test
    @Timeout(30)
    void thatABlockFailsEveryAttemptAtOnceSayingWhy() throws Exception {
        HostLimiters registry = new HostLimiters();
        Recorded events = new Recorded();
        try (RunLimits limits = run(registry, 1, LimitSettings.STANDARD, events)) {
            RunLimits.Pass challenged = limits.enter(URL);
            List<String> started = new CopyOnWriteArrayList<>();
            Attempt waiting = new Attempt(limits, "waiting", started);
            await(() -> state(registry).waiting() == 1, "it waits");
            challenged.answered(Answer.of(Outcome.BLOCKED, "a cf-mitigated header"));
            challenged.close();
            waiting.thread.join(5_000);
            HostBlockedException refused = assertInstanceOf(HostBlockedException.class, waiting.failure.get());
            assertTrue(refused.getMessage().matches("The host host\\.test blocked dc \\(a cf-mitigated header\\): its"
                    + " requests are not sent while the block is active, until "
                    + "\\d{4}-\\d\\d-\\d\\dT\\d\\d:\\d\\d:\\d\\dZ"),
                    refused::getMessage);
            long before = System.nanoTime();
            assertThrows(HostBlockedException.class, () -> limits.enter(URL));
            assertTrue(System.nanoTime() - before < TimeUnit.SECONDS.toNanos(1), "at once");
            assertFalse(limits.retry(challenged), "no retry while it holds");
            assertEquals(List.of("blocked: a cf-mitigated header"), events.blocked);
            assertEquals(List.of(HOST), events.refused);
            assertEquals("BLOCKED", state(registry).block().why());
            assertEquals(0, registry.openPasses());
            // another host is not held
            try (RunLimits.Pass other = limits.enter("https://other.test/")) {
                other.answered(Answer.of(Outcome.OK, "status 200"));
            }
        }
    }

    // a crawl's crawl-delay changes the run's caps on the host once its robots.txt is read: the run keeps the blocks it
    // met there, so the second block of two a run may meet still ends its work on the host
    @Test
    @Timeout(30)
    void thatACrawlDelayKeepsTheBlocksTheRunMet() throws Exception {
        HostLimiters registry = new HostLimiters();
        LimitSettings settings = LimitSettings.of(Duration.ofMinutes(5), Duration.ofMillis(100), Duration.ofMinutes(10),
                true, 2, Duration.ofDays(7));
        Recorded events = new Recorded();
        try (RunLimits limits = run(registry, 4, settings, events)) {
            try (RunLimits.Pass first = limits.enter(URL)) {
                first.answered(Answer.of(Outcome.BLOCKED, "a cf-mitigated header"));
            }
            limits.crawlDelay(HOST, Duration.ofMillis(10));
            try (RunLimits.Pass second = limits.enter(URL)) {
                second.answered(Answer.of(Outcome.BLOCKED, "a cf-mitigated header"));
            }
            assertEquals(List.of(false, true), events.last, "the second block is the run's last on the host");
            assertThrows(HostBlockedException.class, () -> limits.enter(URL), "its work on the host has ended");
            assertEquals(0, registry.openPasses());
        }
    }

    // the crawl-delay of a robots.txt is a cap of the run: two starts on the host are at least that far apart
    @Test
    @Timeout(30)
    void thatACrawlDelaySpacesTheStartsOfTheHost() throws Exception {
        HostLimiters registry = new HostLimiters();
        try (RunLimits limits = run(registry, null)) {
            limits.crawlDelay(HOST, Duration.ofMillis(200));
            long first;
            try (RunLimits.Pass pass = limits.enter(URL)) {
                first = System.nanoTime();
                pass.answered(Answer.of(Outcome.OK, "status 200"));
            }
            long second;
            try (RunLimits.Pass pass = limits.enter(URL)) {
                second = System.nanoTime();
                pass.answered(Answer.of(Outcome.OK, "status 200"));
            }
            long gap = TimeUnit.NANOSECONDS.toMillis(second - first);
            assertTrue(gap >= 190, "the second start waits for the crawl-delay: " + gap + " ms");
        }
    }

    @Test
    @Timeout(30)
    void thatAnAttemptWaitsOutABlockWhenTheSettingsSaySo() throws Exception {
        HostLimiters registry = new HostLimiters();
        LimitSettings settings = LimitSettings.of(Duration.ofMinutes(5), Duration.ofMillis(400), Duration.ofMinutes(10),
                true, 2, Duration.ofDays(7));
        try (RunLimits limits = run(registry, 4, settings, new Recorded())) {
            RunLimits.Pass challenged = limits.enter(URL);
            challenged.answered(Answer.of(Outcome.BLOCKED, "a cf-mitigated header"));
            long blocked = System.nanoTime();
            challenged.close();
            try (RunLimits.Pass probe = limits.enter(URL)) {
                long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - blocked);
                assertTrue(waited >= 390, "it waits out the cool-down: " + waited);
                assertEquals(1, state(registry).limit(), "then probes with one at once");
                probe.answered(Answer.of(Outcome.OK, "status 200"));
            }
        }
    }

    @Test
    @Timeout(30)
    void thatAnInterruptedAttemptHoldsNothingAndPassesTheLineOn() throws Exception {
        HostLimiters registry = new HostLimiters();
        try (RunLimits limits = run(registry, 1)) {
            RunLimits.Pass first = limits.enter(URL);
            List<String> started = new CopyOnWriteArrayList<>();
            Attempt second = new Attempt(limits, "second", started);
            await(() -> state(registry).waiting() == 1, "the second waits");
            Attempt third = new Attempt(limits, "third", started);
            await(() -> state(registry).waiting() == 2, "the third waits behind it");
            second.thread.interrupt();
            second.thread.join(5_000);
            assertInstanceOf(InterruptedException.class, second.failure.get());
            assertEquals(1, state(registry).waiting());
            first.close();
            await(() -> started.equals(List.of("third")), "the third starts");
            third.release(null);
            assertEquals(0, registry.openPasses());
            assertEquals(0, limits.openPasses());
        }
    }

    // refusals of the request's own fault, on a run of four places: four retries, and a tenth of the answers; then none
    @Test
    void thatTheRetryBudgetRefusesPastItsShare() throws Exception {
        HostLimiters registry = new HostLimiters();
        Recorded events = new Recorded();
        try (RunLimits limits = run(registry, 2, LimitSettings.STANDARD, events)) {
            for (int retry = 1; retry <= 5; retry++) {
                RunLimits.Pass failed = limits.enter(URL);
                failed.answered(Answer.of(Outcome.OTHER, "status 400"));
                failed.close();
                assertEquals(retry <= 4, limits.retry(failed), "retry " + retry);
            }
            assertEquals(List.of(HOST), events.refused);
            RunLimits.Pass other = limits.enter("https://other.test/");
            other.close();
            assertTrue(limits.retry(other), "another host has a budget of its own");
        }
    }

    // a run with eight places: a burst of failures of eight attempts at once may each be tried again, and a tenth of
    // the answers on top
    @Test
    void thatTheRetryBudgetAllowsAsManyAsTheRunsPlacesOnTopOfItsShare() throws Exception {
        HostLimiters registry = new HostLimiters();
        try (RunLimits limits = RunLimits.of(registry, Map.of(), 8, LimitSettings.STANDARD, new Recorded())) {
            List<RunLimits.Pass> sent = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                sent.add(limits.enter(URL));
            }
            for (RunLimits.Pass pass : sent) {
                pass.answered(Answer.of(Outcome.BUSY, "status 503"));
                pass.close();
            }
            assertEquals(5, state(registry).limit(), "one cut for the window: 8 x 0.7");
            for (RunLimits.Pass pass : sent) {
                assertTrue(limits.retry(pass), "eight, and a tenth of eight answers");
            }
            RunLimits.Pass ninth = limits.enter(URL);
            ninth.answered(Answer.of(Outcome.OTHER, "status 400"));
            ninth.close();
            assertFalse(limits.retry(ninth), "eight, and a tenth of nine answers, are spent");
        }
    }

    @Test
    void thatAnIdleHostIsDroppedAndAUsedOneKept() throws Exception {
        AtomicLong clock = new AtomicLong();
        HostLimiters registry = new HostLimiters(clock::get);
        LimitSettings settings = LimitSettings.of(Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofMinutes(10),
                false, 2, Duration.ofDays(7));
        RunLimits first = run(registry, 2, settings, new Recorded());
        first.enter(URL).close();
        first.close();
        RunLimits second = RunLimits.of(registry, Map.of(), 4, settings, new Recorded());
        second.enter("https://kept.test/").close();
        clock.addAndGet(Duration.ofMinutes(11).toNanos());
        second.enter("https://new.test/").close();
        assertEquals(List.of("kept.test", "new.test"), registry.hosts().stream().map(HostState::host).toList(),
                "the host no run uses for its idle time is dropped");
        second.close();
        registry.clear();
        assertEquals(List.of(), registry.hosts());
    }

    // a request a fetcher makes of its own runs under the place its page holds at the host: with one place, held by the
    // page, it starts at once, takes no place, and holds nothing once closed; another host's request takes a place
    // there, and one that would wait past its time is let go holding nothing
    @Test
    @Timeout(30)
    void thatARequestOfAFetchersOwnRunsUnderThePlaceOfItsPage() throws Exception {
        HostLimiters registry = new HostLimiters();
        try (RunLimits limits = run(registry, 1)) {
            RunLimits.Pass page = limits.enter(URL);
            RunLimits.Pass own = limits.enterOwn("https://host.test/app.js", "GET", URL, Duration.ofSeconds(5));
            assertNotNull(own, "it does not wait for the place its page holds");
            assertEquals(1, state(registry).inFlight(), "it takes no place");
            own.answered(Answer.of(Outcome.OK, "status 200"));
            own.close();
            assertEquals(1, state(registry).inFlight());
            assertEquals(1, limits.openPasses());

            RunLimits.Pass other = limits.enterOwn(URL, "GET", "https://other.test/page", Duration.ofMillis(200));
            assertEquals(null, other, "a request for a page of another host waits for a place here, within its time");
            assertEquals(0, state(registry).waiting(), "and leaves the line holding nothing");
            page.close();
            assertEquals(0, limits.openPasses());
        }
        assertEquals(0, registry.openPasses());
    }

    // a request of a fetcher's own counts against the spacing: one whose start would come after its time is let go at
    // once, and one within it waits for its start
    @Test
    @Timeout(30)
    void thatARequestOfAFetchersOwnIsSpacedWithinItsTime() throws Exception {
        HostLimiters registry = new HostLimiters();
        Map<String, HostRules> rules = Map.of(HOST, new HostRules(new Caps(null, Duration.ofMillis(500), null, null),
                null, Signals.NONE));
        try (RunLimits limits = RunLimits.of(registry, rules, 4, LimitSettings.STANDARD, new Recorded())) {
            RunLimits.Pass page = limits.enter(URL);
            long start = System.nanoTime();
            assertEquals(null, limits.enterOwn("https://host.test/a.js", "GET", URL, Duration.ofMillis(100)),
                    "its start would come after its time");
            assertTrue(System.nanoTime() - start < TimeUnit.MILLISECONDS.toNanos(400), "it does not wait for it");
            RunLimits.Pass own = limits.enterOwn("https://host.test/a.js", "GET", URL, Duration.ofSeconds(5));
            assertTrue(System.nanoTime() - start >= TimeUnit.MILLISECONDS.toNanos(450), "it waits for its start");
            own.close();
            page.close();
            assertEquals(0, limits.openPasses());
        }
    }

    // a request of a fetcher's own under its page's place tells the host's controller its outcome, not its latency:
    // its quick answers end no window, while its 429 pauses the host
    @Test
    @Timeout(30)
    void thatARequestOfAFetchersOwnTellsItsOutcomeAndNotItsLatency() throws Exception {
        HostLimiters registry = new HostLimiters();
        Recorded events = new Recorded();
        try (RunLimits limits = run(registry, 2, LimitSettings.STANDARD, events)) {
            RunLimits.Pass page = limits.enter(URL);
            for (int i = 0; i < 50; i++) {
                RunLimits.Pass own = limits.enterOwn("https://host.test/app" + i + ".js", "GET", URL,
                        Duration.ofSeconds(5));
                own.answered(Answer.of(Outcome.OK, "status 200"));
                own.close();
            }
            assertEquals(List.of(), events.windows, "fifty answers of scripts end no window of the host");
            RunLimits.Pass told = limits.enterOwn("https://host.test/late.js", "GET", URL, Duration.ofSeconds(5));
            told.answered(new Answer(Outcome.BUSY_TOLD, Optional.of(Duration.ofSeconds(2)), "status 429"));
            told.close();
            assertEquals(1, events.paused.size(), "a script's 429 pauses the host: " + events.paused);
            assertTrue(state(registry).pause().compareTo(Duration.ZERO) > 0);
            page.close();
            assertEquals(0, limits.openPasses());
        }
        assertEquals(0, registry.openPasses());
    }

    // a request of a fetcher's own that ends after its run left the host (a wait its fetcher stopped and did not wait
    // for): its gate, which asks nothing of the run gone, is not dropped while it is out, so the pass gives back to
    // the gate it entered; and a run that left joins no host again, so its caps never hold anywhere for good
    @Test
    void thatARequestOfAFetchersOwnThatEndsAfterItsRunLeftGivesBackSafely() throws Exception {
        AtomicLong clock = new AtomicLong();
        HostLimiters registry = new HostLimiters(clock::get);
        LimitSettings settings = LimitSettings.of(Duration.ofMinutes(5), Duration.ofMinutes(15), Duration.ofMinutes(10),
                false, 2, Duration.ofDays(7));
        RunLimits run = run(registry, 2, settings, new Recorded());
        RunLimits.Pass page = run.enter(URL);
        RunLimits.Pass own = run.enterOwn("https://host.test/app.js", "GET", URL, Duration.ofSeconds(5));
        RunLimits.Pass other = run.enterOwn("https://other.test/lib.js", "GET", URL, Duration.ofSeconds(5));
        page.close();
        run.close();
        Duration wait = Duration.ofSeconds(5);
        assertThrows(IllegalStateException.class, () -> run.enterOwn("https://third.test/x.js", "GET", URL, wait),
                "a run that left joins no host");

        clock.addAndGet(Duration.ofMinutes(11).toNanos());
        RunLimits second = RunLimits.of(registry, Map.of(), 4, settings, new Recorded());
        second.enter("https://new.test/").close();
        assertEquals(List.of("host.test", "new.test", "other.test"), registry.hosts().stream().map(HostState::host)
                .toList(), "a host a request is still out at is not dropped, and none was joined for the run gone");
        assertTrue(registry.hosts().stream().allMatch(host -> host.runs() <= 1));
        assertEquals(0, state(registry).runs(), "the run gone is not on the host");

        own.answered(Answer.of(Outcome.OK, "status 200"));
        own.close();
        other.answered(Answer.of(Outcome.OK, "status 200"));
        other.close();
        assertEquals(0, run.openPasses());
        assertEquals(0, registry.openPasses());
        clock.addAndGet(Duration.ofMinutes(11).toNanos());
        second.enter("https://newer.test/").close();
        assertEquals(List.of("new.test", "newer.test"), registry.hosts().stream().map(HostState::host).toList(),
                "once given back, the hosts are idle and dropped");
        second.close();
        registry.clear();
    }

    // the events a run tells
    static final class Recorded implements HostEvents {
        final List<String> limits = Collections.synchronizedList(new ArrayList<>());
        final List<String> paused = Collections.synchronizedList(new ArrayList<>());
        final List<String> blocked = Collections.synchronizedList(new ArrayList<>());
        final List<Boolean> last = Collections.synchronizedList(new ArrayList<>());
        final List<String> refused = Collections.synchronizedList(new ArrayList<>());
        final List<LimitWindow> windows = Collections.synchronizedList(new ArrayList<>());

        @Override
        public void limitWindowEnded(String host, LimitWindow window) {
            windows.add(window);
        }

        @Override
        public void limitChanged(String host, int from, int to, String why) {
            limits.add(from + " -> " + to + ": " + why);
        }

        @Override
        public void hostPaused(String host, Duration wait, String why) {
            paused.add("paused: " + why);
        }

        @Override
        public void hostBlocked(String host, String why, boolean last) {
            blocked.add("blocked: " + why);
            this.last.add(last);
        }

        @Override
        public void retryRefused(String host) {
            refused.add(host);
        }
    }
}
