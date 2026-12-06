package io.descoped.dc.core.limits;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Comparator;
import java.util.Deque;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/*
 * The controller against a model host, on a virtual clock, with a gate as plain as the engine's will be: as many
 * attempts in flight as the decision's limit, one start per spacing, none while paused or blocked, and always more work
 * to do. The host answers in base / (1 - load / capacity), the load being the attempts in flight when one is sent, and
 * times out at its capacity; it answers 429 with Retry-After above a rate of starts, and a challenge page to a burst of
 * starts (more than 4 within 10 ms). Over 15 minutes from a probe of 1, the limit must settle in a band below the
 * capacity, the host must never see a burst, a time-out or a start within a Retry-After it gave.
 */
class ControllerConvergenceTest {

    static final long MS = 1_000_000L;
    static final long S = 1_000 * MS;
    static final int CAPACITY = 32;
    static final long RUN = 15 * 60 * S;
    static final long WARM_UP = 2 * 60 * S;

    @Test
    void thatTheLimitSettlesBelowTheCapacityOfAHostThatGetsSlower() {
        for (long seed = 1; seed <= 5; seed++) {
            ModelHost host = new ModelHost(CAPACITY, 50 * MS, 1_000);
            Run run = new Run(Controller.probing(Caps.NONE, Defaults.STANDARD, new Random(seed), 0), host);
            run.until(RUN, WARM_UP);
            assertEquals(0, host.blocked, "a burst: " + run);
            assertEquals(0, host.timedOut, "the capacity reached: " + run);
            assertEquals(0, host.told, run.toString());
            // the latency guard holds the limit where the host answers in 1.5 to 2 times its own latency
            assertTrue(run.least >= CAPACITY / 3 && run.most <= CAPACITY * 2 / 3, run.toString());
        }
    }

    @Test
    void thatTheLimitSettlesUnderTheRateAHostTellsWithRetryAfter() {
        for (long seed = 1; seed <= 5; seed++) {
            ModelHost host = new ModelHost(CAPACITY, 50 * MS, 120);
            Run run = new Run(Controller.probing(Caps.NONE, Defaults.STANDARD, new Random(seed), 0), host);
            run.until(RUN, WARM_UP);
            assertEquals(0, host.blocked, "a burst: " + run);
            assertEquals(0, host.timedOut, "the capacity reached: " + run);
            assertEquals(0, host.ignored, "a start within a Retry-After: " + run);
            assertTrue(host.told > 0 && host.told * 50 < host.answered, "under 2 % told to wait: " + run);
            assertTrue(run.least >= 3 && run.most <= CAPACITY / 2, run.toString());
        }
    }

    // the host: its latency rises with its load, and it says busy, times out or challenges
    static final class ModelHost {

        static final int BURST = 4;
        static final long BURST_SPAN = 10 * MS;
        static final Duration RETRY_AFTER = Duration.ofSeconds(1);

        final int capacity;
        final long baseNanos;
        final int ratePerSecond;
        final Deque<Long> starts = new ArrayDeque<>();
        // the last 429: when its answer reaches dc, and the end of the wait it asks for
        long toldAt;
        long quietUntil;
        int answered;
        int told;
        int ignored;
        int timedOut;
        int blocked;

        ModelHost(int capacity, long baseNanos, int ratePerSecond) {
            this.capacity = capacity;
            this.baseNanos = baseNanos;
            this.ratePerSecond = ratePerSecond;
        }

        Attempt send(long now, int load, long generation) {
            if (told > 0 && now - toldAt >= 0 && now - quietUntil < 0) {
                ignored++;
            }
            while (!starts.isEmpty() && now - starts.peekFirst() >= S) {
                starts.pollFirst();
            }
            long inBurst = starts.stream().filter(start -> now - start < BURST_SPAN).count();
            starts.addLast(now);
            if (inBurst >= BURST) {
                blocked++;
                return new Attempt(now, now + baseNanos, Outcome.BLOCKED, null, load, generation);
            }
            if (starts.size() > ratePerSecond) {
                told++;
                toldAt = now + 5 * MS;
                quietUntil = toldAt + RETRY_AFTER.toNanos();
                return new Attempt(now, toldAt, Outcome.BUSY_TOLD, RETRY_AFTER, load, generation);
            }
            if (load >= capacity) {
                timedOut++;
                return new Attempt(now, now + 10 * S, Outcome.BUSY, null, load, generation);
            }
            answered++;
            long latency = (long) (baseNanos / (1 - (double) load / capacity));
            return new Attempt(now, now + latency, Outcome.OK, null, load, generation);
        }
    }

    record Attempt(long sentAt, long doneAt, Outcome outcome, Duration retryAfter, int load, long generation) {

        Sample sample() {
            return new Sample(sentAt, doneAt, outcome, Optional.ofNullable(retryAfter), load, generation);
        }
    }

    // the gate and the clock: starts what the decision allows, then moves to the next answer, start or second
    static final class Run {

        final Controller controller;
        final ModelHost host;
        final PriorityQueue<Attempt> inFlight = new PriorityQueue<>(Comparator.comparingLong(Attempt::doneAt));
        long now;
        long nextStart;
        Decision decision;
        int least = Integer.MAX_VALUE;
        int most;

        Run(Controller controller, ModelHost host) {
            this.controller = controller;
            this.host = host;
            this.decision = controller.onIdle(0);
        }

        void until(long end, long warmUp) {
            long tick = S;
            while (now < end) {
                while (inFlight.size() < decision.limit() && decision.mayStart(now) && now - nextStart >= 0) {
                    inFlight.add(host.send(now, inFlight.size() + 1, decision.generation()));
                    nextStart = now + decision.spacing().toNanos();
                }
                long next = tick;
                if (!inFlight.isEmpty()) {
                    next = Math.min(next, inFlight.peek().doneAt());
                }
                if (inFlight.size() < decision.limit()) {
                    long start = Math.max(nextStart, decision.pauseUntilNanos());
                    if (decision.block() != null) {
                        start = Math.max(start, decision.block().untilNanos());
                    }
                    if (start > now) {
                        next = Math.min(next, start);
                    }
                }
                now = Math.max(now, next);
                if (!inFlight.isEmpty() && inFlight.peek().doneAt() <= now) {
                    decision = controller.onSample(now, inFlight.poll().sample());
                } else {
                    decision = controller.onIdle(now);
                }
                if (now >= tick) {
                    tick += S;
                    if (now >= warmUp) {
                        least = Math.min(least, controller.limit());
                        most = Math.max(most, controller.limit());
                    }
                }
            }
        }

        @Override
        public String toString() {
            return "limit " + least + " to " + most + " after the warm-up; answered " + host.answered + ", told "
                    + host.told + ", timed out " + host.timedOut + ", challenged " + host.blocked + "; " + controller;
        }
    }
}
