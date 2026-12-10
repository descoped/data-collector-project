package io.descoped.dc.core.limits;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/**
 * What the operator's configuration sets for the limiter. A text never sets any of it.
 *
 * @param defaults     the constants of the controller: {@link Defaults#STANDARD} with the longest pause a
 *                     {@code Retry-After} gives ({@code data.collector.http.retry-after.max}), the cool-down of a
 *                     block ({@code data.collector.limits.block-cool-down}) and how long a ceiling a block left holds
 *                     ({@code data.collector.limits.forget})
 * @param idle         how long a host no run uses and no attempt is at keeps its gate before it is dropped
 *                     ({@code data.collector.limits.idle})
 * @param waitForBlock whether an attempt to a blocked host waits until the block's cool-down ends, instead of failing
 *                     at once ({@code data.collector.limits.wait-for-block}); a run's last block fails it whatever
 *                     this says
 * @param blocksPerRun the blocks of a host a run meets that end its work on the host: from then every attempt of the
 *                     run to the host fails at once, while other runs probe it after the cool-down
 *                     ({@code data.collector.limits.blocks-per-run})
 * @param budgetWait   the longest an attempt waits for the units of a host's budget to come free: one that would wait
 *                     longer ends the run's work on the host ({@code data.collector.limits.budget-wait})
 */
public record LimitSettings(Defaults defaults, Duration idle, boolean waitForBlock, int blocksPerRun,
                            Duration budgetWait) {

    /**
     * The longest wait for a budget's units when the configuration sets none: an hour.
     */
    public static final Duration BUDGET_WAIT = Duration.ofHours(1);

    /**
     * dc's settings: the standard constants, 10 minutes idle, no wait for a block, and a run's second block of a host
     * ends its work there (the host limiter plan, section 3: a block lasts hours, and pressing on makes it longer).
     */
    public static final LimitSettings STANDARD = new LimitSettings(Defaults.STANDARD, Duration.ofMinutes(10), false, 2,
            BUDGET_WAIT);

    /**
     * Checks the settings.
     *
     * @throws NullPointerException     when a part is {@code null}
     * @throws IllegalArgumentException when the idle time or the budget wait is negative, or the blocks per run under 1
     */
    public LimitSettings {
        Objects.requireNonNull(defaults, "defaults");
        Objects.requireNonNull(idle, "idle");
        Objects.requireNonNull(budgetWait, "budgetWait");
        if (budgetWait.isNegative()) {
            throw new IllegalArgumentException("The longest wait for a budget is not negative: " + budgetWait);
        }
        if (idle.isNegative()) {
            throw new IllegalArgumentException("The idle time of a host is not negative: " + idle);
        }
        if (blocksPerRun < 1) {
            throw new IllegalArgumentException("A run's work on a host ends at its first block or later: "
                    + blocksPerRun);
        }
    }

    /**
     * The settings of a configuration.
     *
     * @param retryAfterMax the longest pause a {@code Retry-After} gives; zero is taken as the least pause there is
     * @param coolDown      the cool-down of a block; zero is taken as the least there is
     * @param idle          how long an idle host keeps its gate
     * @param waitForBlock  whether an attempt to a blocked host waits
     * @param blocksPerRun  the blocks of a host that end a run's work on it
     * @param forget        how long after its last block the ceiling a block left rises again, above zero (read with
     *                      {@link #forget(String)})
     * @return the settings
     * @throws IllegalArgumentException when the forget time is not above zero
     */
    public static LimitSettings of(Duration retryAfterMax, Duration coolDown, Duration idle, boolean waitForBlock,
                                   int blocksPerRun, Duration forget) {
        Defaults standard = Defaults.STANDARD;
        Defaults.Cuts cuts = standard.cuts();
        Defaults.Blocks blocks = standard.blocks();
        Defaults defaults = new Defaults(standard.windows(),
                new Defaults.Cuts(cuts.holdOver(), cuts.cutOver(), cuts.slow(), cuts.busy(), cuts.busyTold(),
                        positive(retryAfterMax), cuts.noise()),
                new Defaults.Blocks(blocks.refusals(), positive(coolDown), forget),
                standard.baselines(), standard.retries(), standard.jitter());
        return new LimitSettings(defaults, idle, waitForBlock, blocksPerRun, BUDGET_WAIT);
    }

    /**
     * These settings with another longest wait for a budget's units.
     *
     * @param wait the wait, zero or more
     * @return the settings
     * @throws IllegalArgumentException when the wait is negative
     */
    public LimitSettings withBudgetWait(Duration wait) {
        return new LimitSettings(defaults, idle, waitForBlock, blocksPerRun, wait);
    }

    /**
     * The key of the forget time in the configuration.
     */
    public static final String FORGET = "data.collector.limits.forget";

    /**
     * Reads the forget time of the configuration ({@code data.collector.limits.forget}): the one reading of it, for a
     * run and for the server's store of host state alike.
     *
     * @param value the value, or {@code null} or blank when it is not set
     * @return the time: an ISO-8601 duration above zero, 7 days when it is not set
     * @throws IllegalArgumentException when it is not an ISO-8601 duration, or not above zero; the message names the
     *                                  key, never the value
     */
    public static Duration forget(String value) {
        if (value == null || value.isBlank()) {
            return Defaults.STANDARD.blocks().forget();
        }
        try {
            Duration forget = Duration.parse(value.strip());
            if (!forget.isNegative() && !forget.isZero()) {
                return forget;
            }
        } catch (DateTimeParseException _) {
            // said below
        }
        throw new IllegalArgumentException(FORGET + " is not an ISO-8601 duration above zero, such as P7D");
    }

    /**
     * How long after its last block the ceiling a block left rises again.
     *
     * @return the time
     */
    public Duration forget() {
        return defaults.blocks().forget();
    }

    private static Duration positive(Duration duration) {
        return duration.isZero() ? Duration.ofNanos(1) : duration;
    }
}
