package io.descoped.dc.core.limits;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Optional;
import java.util.Random;

/*
 * Random sequences of answers, idle times, new caps and retries (seeded; 10,000 sequences, each from a random time on
 * the clock, so the wrap of System.nanoTime() is crossed too), and after every call the rules that no sequence may
 * break: the limit in [1, the caps and the ceiling], the ceiling never rising, the spacing never under the caps', no
 * start while paused or blocked, a block never lifting before its time (the last never), no retry while blocked, no
 * block from an answer sent before the last block, at
 * most one cut per window (a cut needs an answer sent after the cut before it; a sample of an older generation never
 * cuts again, it only makes the cut of its own window stronger).
 */
class ControllerPropertyTest {

    static final int SEQUENCES = 10_000;
    static final long MS = 1_000_000L;
    static final long S = 1_000 * MS;
    static final Defaults D = Defaults.STANDARD;

    @Test
    void thatNoSequenceBreaksTheRules() {
        Random seeds = new Random(1);
        for (int sequence = 0; sequence < SEQUENCES; sequence++) {
            new Sequence(seeds.nextLong()).run();
        }
    }

    static final class Sequence {

        final long seed;
        final Random random;
        long now;
        Caps caps;
        Controller controller;
        Decision decision;
        int step;

        // what the rules are checked against
        long pauseUntil;
        Block block;
        int ceiling;
        long generation;
        int blocks;
        long blockGeneration;
        int limit;
        boolean freshSinceCut;

        Sequence(long seed) {
            this.seed = seed;
            this.random = new Random(seed);
        }

        void run() {
            now = random.nextLong();
            pauseUntil = now;
            caps = caps();
            Random jitter = new Random(seed);
            controller = switch (random.nextInt(3)) {
                case 0 -> Controller.probing(caps, D, jitter, now);
                case 1 -> {
                    if (caps.atOnce() == null) {
                        caps = new Caps(1 + random.nextInt(32), caps.minSpacing(), caps.crawlDelay(), caps.ceiling());
                    }
                    yield Controller.declared(caps, D, jitter, now);
                }
                default -> Controller.startingAt(1 + random.nextInt(64), caps, D, jitter, now);
            };
            decision = controller.onIdle(now);
            remember();
            int steps = 20 + random.nextInt(400);
            for (step = 0; step < steps; step++) {
                now += pause();
                int action = random.nextInt(100);
                if (action < 75) {
                    sample();
                } else if (action < 95) {
                    called(controller.onIdle(now), null, false);
                } else if (action < 98) {
                    caps = caps();
                    called(controller.onCaps(now, caps), null, true);
                } else {
                    retry();
                }
            }
        }

        void sample() {
            int latency = 1 + random.nextInt(2_000);
            Outcome outcome = outcome();
            Optional<Duration> retryAfter = outcome == Outcome.BUSY_TOLD && random.nextBoolean()
                    ? Optional.of(Duration.ofSeconds(random.nextInt(600)))
                    : Optional.empty();
            long sentIn = Math.max(0, generation - random.nextInt(4));
            Sample sample = new Sample(now - latency * MS, now, outcome, retryAfter,
                    1 + random.nextInt(decision.limit() + 3), sentIn);
            if (outcome == Outcome.BUSY_TOLD) {
                long told = Math.min(retryAfter.orElse(Duration.ZERO).toNanos(), D.cuts().retryAfterMax().toNanos());
                if (now + told - pauseUntil > 0) {
                    pauseUntil = now + told;
                }
            }
            called(controller.onSample(now, sample), sample, false);
        }

        void retry() {
            boolean may = controller.mayRetry(now);
            check(!may || block == null || !block.inForce(now), "a retry while blocked");
            if (may) {
                controller.onRetry(now);
            }
        }

        void called(Decision next, Sample sample, boolean newCaps) {
            int bound = Math.min(caps.mostAtOnce(), controller.ceiling());
            check(next.limit() >= 1 && next.limit() <= bound, "the limit " + next.limit() + " outside [1, " + bound + "]");
            check(controller.limit() >= 1 && controller.limit() <= bound, "the state's limit outside its bounds");
            check(next.limit() <= controller.limit(), "the decision over the state's limit");
            check(controller.ceiling() <= ceiling, "the ceiling rose");
            check(next.spacing().toNanos() >= caps.leastSpacingNanos(), "the spacing under the caps");

            check(next.pauseUntilNanos() - pauseUntil >= 0 || now - pauseUntil >= 0, "a pause ended before its time");
            if (pauseUntil - now > 0) {
                check(!next.mayStart(now), "a start while paused");
            }
            if (block != null && block.inForce(now)) {
                check(next.block() != null && next.block().count() >= block.count(), "a block lifted before its time");
                check(!next.mayStart(now), "a start while blocked");
                check(!controller.mayRetry(now), "a retry while blocked");
            }

            int blockRises = controller.blocks() - blocks;
            long rises = next.generation() - generation;
            long cuts = rises - blockRises;
            boolean fresh = sample != null && sample.generationWhenSent() == generation;
            check(rises >= 0 && cuts >= 0 && cuts <= 1, "more than one cut in one call: " + rises);
            check(blockRises == 0 || sample != null && sample.generationWhenSent() >= blockGeneration,
                    "a block from an answer sent before the last block");
            if (blockRises > 0) {
                blockGeneration = next.generation();
            }
            if (cuts == 1) {
                check(freshSinceCut || fresh, "a cut with no answer sent since the last cut");
            }
            if (controller.limit() < limit && rises == 0 && !newCaps) {
                check(sample != null && sample.generationWhenSent() == generation - 1
                                && (sample.outcome() == Outcome.BUSY || sample.outcome() == Outcome.BUSY_TOLD),
                        "the limit cut with no new generation, other than by a stronger answer of the window that cut");
            }
            freshSinceCut = rises == 0 && (freshSinceCut || fresh);
            decision = next;
            remember();
        }

        void remember() {
            if (decision.block() != null) {
                block = decision.block();
            }
            ceiling = controller.ceiling();
            generation = decision.generation();
            blocks = controller.blocks();
            limit = controller.limit();
        }

        long pause() {
            int kind = random.nextInt(100);
            if (kind < 80) {
                return random.nextLong(200 * MS);
            }
            if (kind < 95) {
                return random.nextLong(30 * S);
            }
            return random.nextLong(20 * 60 * S);
        }

        Outcome outcome() {
            int kind = random.nextInt(100);
            if (kind < 60) {
                return Outcome.OK;
            }
            if (kind < 70) {
                return Outcome.BUSY;
            }
            if (kind < 78) {
                return Outcome.BUSY_TOLD;
            }
            if (kind < 85) {
                return Outcome.REFUSED;
            }
            if (kind < 87) {
                return Outcome.BLOCKED;
            }
            return Outcome.OTHER;
        }

        Caps caps() {
            Integer atOnce = random.nextBoolean() ? 1 + random.nextInt(32) : null;
            Duration spacing = random.nextBoolean() ? Duration.ofMillis(random.nextInt(1_000)) : null;
            Duration crawlDelay = random.nextInt(4) == 0 ? Duration.ofSeconds(random.nextInt(30)) : null;
            Integer remembered = random.nextInt(4) == 0 ? 1 + random.nextInt(16) : null;
            return new Caps(atOnce, spacing, crawlDelay, remembered);
        }

        void check(boolean holds, String rule) {
            if (!holds) {
                throw new AssertionError(rule + " (seed " + seed + ", step " + step + "; " + controller + ")");
            }
        }
    }
}
