package io.descoped.dc.core.limits;

import java.time.Duration;

/**
 * The constants of the controller, the same for every source; an operator may set them in configuration, a text
 * never does. {@link #STANDARD} holds dc's values, each with where it comes from.
 *
 * @param windows   what a window of answers is
 * @param cuts      the latency classes and how much each bad signal cuts
 * @param blocks    what a block is and how long it lasts
 * @param baselines how the latency baseline is kept
 * @param retries   the retry budget of a host
 * @param jitter    the spread of the spacing, as a share of it either way
 */
public record Defaults(Windows windows, Cuts cuts, Blocks blocks, Baselines baselines, Retries retries,
                       double jitter) {

    /**
     * Checks the values, so that a bad setting fails when it is read, not inside the controller.
     *
     * @throws IllegalArgumentException when a part is missing or the jitter is not in [0, 1)
     */
    public Defaults {
        if (windows == null || cuts == null || blocks == null || baselines == null || retries == null) {
            throw new IllegalArgumentException("Every part of the limiter's defaults is required");
        }
        if (!(jitter >= 0 && jitter < 1)) {
            throw new IllegalArgumentException("The jitter must be at least 0 and under 1: " + jitter);
        }
    }

    /**
     * dc's values.
     */
    public static final Defaults STANDARD = new Defaults(
            // One window is the answers of the attempts at once, as a TCP window is one round trip of the segments in
            // flight (RFC 5681); at least 5 answers so a percentile means something, at most 50 and 10 seconds so a
            // wide or slow host is still judged often (dc's).
            new Windows(5, 50, Duration.ofSeconds(10)),
            new Cuts(
                    // Netflix concurrency-limits, Gradient2Limit: an RTT tolerance of 1.5 over the long-term RTT
                    1.5,
                    // dc's: a window twice as slow as the baseline is queueing at the host, so it is cut
                    2.0,
                    // Netflix concurrency-limits, AIMDLimit: a back-off ratio of 0.9 on a latency signal
                    0.9,
                    // CUBIC (RFC 9438): a multiplicative decrease of 0.7, gentler than Reno for a signal without a word
                    0.7,
                    // RFC 5681: the window halved when the network says so; here the host said it, with Retry-After
                    0.5,
                    // data.collector.http.retry-after.max, as the engine had before the limiter
                    Duration.ofMinutes(5),
                    // dc's: a window slower than the baseline by 10 ms or less is the noise of the machine that runs dc
                    // (a pause of its collector, its scheduler), not a queue at the host; a host whose answers take a
                    // few milliseconds is judged by its busy answers and its timeouts
                    Duration.ofMillis(10)),
            // the host limiter plan (2026-12-06), section 3: three refusals in a window, a cool-down of 15 minutes
            // (data.collector.limits.block-cool-down); how many blocks end a run's work on the host is the gate's to
            // count, per run (data.collector.limits.blocks-per-run); section 6: a ceiling rises again after 7 days
            // without a block (data.collector.limits.forget), so a host that was busy once is not slow for ever
            new Blocks(3, Duration.ofMinutes(15), Duration.ofDays(7)),
            // BBR's min-RTT filter and its ProbeRTT (the lowest RTT of a span; when it was not refreshed for a while,
            // measured again with few packets in flight, so the queue the sender makes is not in it), scaled to the
            // answers of a web host: the lowest median over 5 minutes, measured again at 2 at once when it was not
            // refreshed for 60 seconds
            new Baselines(Duration.ofMinutes(5), Duration.ofSeconds(60), 2),
            // Google SRE book, chapter 22 (Addressing Cascading Failures): retries at most 10 % of the requests; plus
            // 3 (dc's) so a host with few requests may retry at all; over 2 minutes
            new Retries(0.1, 3, Duration.ofMinutes(2)),
            // Scrapy's RANDOMIZE_DOWNLOAD_DELAY spreads a delay so the starts do not come in step; dc's spread is
            // narrower, 10 % either way, so the drip stays even
            0.1);

    /**
     * What a window of answers is: it ends after so many answers, the limit at its start bounded by {@code least}
     * and {@code most}, or after {@code longest}, whichever comes first.
     *
     * @param least   the fewest answers of a window
     * @param most    the most answers of a window
     * @param longest the longest a window lasts
     */
    public record Windows(int least, int most, Duration longest) {

        /**
         * Checks the values.
         *
         * @throws IllegalArgumentException when {@code least} is under 1, {@code most} under {@code least}, or
         *                                  {@code longest} not positive
         */
        public Windows {
            if (least < 1 || most < least) {
                throw new IllegalArgumentException("A window needs at least 1 response, and "
                        + "its maximum is at least its minimum: "
                        + least + ", " + most);
            }
        if (longest == null || longest.isNegative() || longest.isZero()) {
            throw new IllegalArgumentException("longest must be a positive time: " + longest);
        }
        }
    }

    /**
     * The latency classes and the cuts. Every cut multiplies the limit and rounds down, to at least 1.
     *
     * @param holdOver      a window's 90th percentile over this many times the baseline holds the limit
     * @param cutOver       over this many times the baseline it cuts by {@code slow}
     * @param slow          the cut of a slow window
     * @param busy          the cut of {@link Outcome#BUSY}
     * @param busyTold      the cut of {@link Outcome#BUSY_TOLD}
     * @param retryAfterMax the longest pause a {@code Retry-After} gives
     * @param noise         a window's 90th percentile at most this much over the baseline is never slow
     */
    public record Cuts(double holdOver, double cutOver, double slow, double busy, double busyTold,
                       Duration retryAfterMax, Duration noise) {

        /**
         * Checks the values.
         *
         * @throws IllegalArgumentException when {@code holdOver} is not over 1, {@code cutOver} under
         *                                  {@code holdOver}, a cut not in (0, 1), {@code retryAfterMax} not
         *                                  positive, or {@code noise} negative
         */
        public Cuts {
            if (!(holdOver > 1 && cutOver >= holdOver)) {
                throw new IllegalArgumentException("The latency classes must be over 1 and in order: "
                        + holdOver + ", " + cutOver);
            }
            for (double cut : new double[]{slow, busy, busyTold}) {
                if (!(cut > 0 && cut < 1)) {
                    throw new IllegalArgumentException("A cut must be over 0 and under 1: " + cut);
                }
            }
        if (retryAfterMax == null || retryAfterMax.isNegative() || retryAfterMax.isZero()) {
            throw new IllegalArgumentException("retryAfterMax must be a positive time: " + retryAfterMax);
        }
        if (noise == null || noise.isNegative()) {
            throw new IllegalArgumentException("noise must be zero or a positive time: " + noise);
        }
        }
    }

    /**
     * What a block is.
     *
     * @param refusals the {@link Outcome#REFUSED} answers in one window that are a block
     * @param coolDown how long a block lasts before the host is probed again
     * @param forget   how long after its last block the ceiling a block left rises again
     */
    public record Blocks(int refusals, Duration coolDown, Duration forget) {

        /**
         * Checks the values.
         *
         * @throws IllegalArgumentException when {@code refusals} is under 1, or {@code coolDown} or {@code forget}
         *                                  not positive
         */
        public Blocks {
            if (refusals < 1) {
                throw new IllegalArgumentException("A block needs at least 1 refusal: " + refusals);
            }
            if (coolDown == null || coolDown.isNegative() || coolDown.isZero()) {
                throw new IllegalArgumentException("coolDown must be a positive time: " + coolDown);
            }
            if (forget == null || forget.isNegative() || forget.isZero()) {
                throw new IllegalArgumentException("forget must be a positive time: " + forget);
            }
        }
    }

    /**
     * How the baseline of a host's latency is kept: the lowest median of a window over {@code span}; when no window
     * refreshed it (a median at most the baseline) for {@code remeasureAfter}, it is measured again with at most
     * {@code remeasureAt} attempts in flight, so it follows a host that got slower for good and holds no queue dc
     * makes.
     *
     * @param span           how long a window's median counts toward the baseline
     * @param remeasureAfter how long the baseline goes without a refresh before it is measured again
     * @param remeasureAt    the most attempts in flight while it is measured again
     */
    public record Baselines(Duration span, Duration remeasureAfter, int remeasureAt) {

        /**
         * Checks the values.
         *
         * @throws IllegalArgumentException when a time is not positive, or {@code remeasureAt} is under 1
         */
        public Baselines {
        if (span == null || span.isNegative() || span.isZero()) {
            throw new IllegalArgumentException("span must be a positive time: " + span);
        }
        if (remeasureAfter == null || remeasureAfter.isNegative() || remeasureAfter.isZero()) {
            throw new IllegalArgumentException("remeasureAfter must be a positive time: " + remeasureAfter);
        }
            if (remeasureAt < 1) {
                throw new IllegalArgumentException("The baseline is measured with at least 1 in flight: "
                        + remeasureAt);
            }
        }
    }

    /**
     * The retry budget of a host: in the last {@code span}, at most {@code ratio} of its answers plus {@code extra}
     * retries.
     *
     * @param ratio the share of the answers
     * @param extra the retries on top
     * @param span  the time counted
     */
    public record Retries(double ratio, int extra, Duration span) {

        /**
         * Checks the values.
         *
         * @throws IllegalArgumentException when {@code ratio} is not in [0, 1], {@code extra} is negative, or
         *                                  {@code span} not positive
         */
        public Retries {
            if (!(ratio >= 0 && ratio <= 1) || extra < 0) {
                throw new IllegalArgumentException("A retry budget is a share in [0, 1] and extra retries of 0 or "
                        + "more: " + ratio + ", " + extra);
            }
        if (span == null || span.isNegative() || span.isZero()) {
            throw new IllegalArgumentException("span must be a positive time: " + span);
        }
        }
    }
}
