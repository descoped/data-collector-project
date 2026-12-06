package io.descoped.dc.core.limits;

import java.time.Duration;
import java.util.Objects;

/**
 * What the operator's configuration sets for the limiter. A text never sets any of it.
 *
 * @param defaults     the constants of the controller: {@link Defaults#STANDARD} with the longest pause a
 *                     {@code Retry-After} gives ({@code data.collector.http.retry-after.max}) and the cool-down of a
 *                     block ({@code data.collector.limits.block-cool-down})
 * @param idle         how long a host no run uses and no attempt is at keeps its gate before it is dropped
 *                     ({@code data.collector.limits.idle})
 * @param waitForBlock whether an attempt to a blocked host waits until the block's cool-down ends, instead of failing
 *                     at once ({@code data.collector.limits.wait-for-block}); a last block fails it whatever this says
 */
public record LimitSettings(Defaults defaults, Duration idle, boolean waitForBlock) {

    /**
     * dc's settings: the standard constants, 10 minutes idle, no wait for a block.
     */
    public static final LimitSettings STANDARD = new LimitSettings(Defaults.STANDARD, Duration.ofMinutes(10), false);

    /**
     * Checks the settings.
     *
     * @throws NullPointerException     when a part is {@code null}
     * @throws IllegalArgumentException when the idle time is negative
     */
    public LimitSettings {
        Objects.requireNonNull(defaults, "defaults");
        Objects.requireNonNull(idle, "idle");
        if (idle.isNegative()) {
            throw new IllegalArgumentException("The idle time of a host is not negative: " + idle);
        }
    }

    /**
     * The settings of a configuration.
     *
     * @param retryAfterMax the longest pause a {@code Retry-After} gives; zero is taken as the least pause there is
     * @param coolDown      the cool-down of a block; zero is taken as the least there is
     * @param idle          how long an idle host keeps its gate
     * @param waitForBlock  whether an attempt to a blocked host waits
     * @return the settings
     */
    public static LimitSettings of(Duration retryAfterMax, Duration coolDown, Duration idle, boolean waitForBlock) {
        Defaults standard = Defaults.STANDARD;
        Defaults.Cuts cuts = standard.cuts();
        Defaults.Blocks blocks = standard.blocks();
        Defaults defaults = new Defaults(standard.windows(),
                new Defaults.Cuts(cuts.holdOver(), cuts.cutOver(), cuts.slow(), cuts.busy(), cuts.busyTold(),
                        positive(retryAfterMax), cuts.noise()),
                new Defaults.Blocks(blocks.refusals(), positive(coolDown), blocks.toEnd()),
                standard.baselines(), standard.retries(), standard.jitter());
        return new LimitSettings(defaults, idle, waitForBlock);
    }

    private static Duration positive(Duration duration) {
        return duration.isZero() ? Duration.ofNanos(1) : duration;
    }
}
