package io.descoped.dc.core.limits;

import java.time.Duration;

/**
 * The hard caps that hold for a host: a decision of the controller never passes them, whatever it learned.
 *
 * @param atOnce     the most attempts in flight at once that the text declares ({@code at most n at once}), or
 *                   {@code null} for none
 * @param minSpacing the least time between two starts the text declares ({@code at most n per second}, as
 *                   {@code 1 s / n}), or {@code null} for none
 * @param crawlDelay the {@code crawl-delay} of the host's {@code robots.txt} (a crawl only), or {@code null} for none
 * @param ceiling    the most at once remembered for the host (from a block in an earlier run), or {@code null} for
 *                   none
 */
public record Caps(Integer atOnce, Duration minSpacing, Duration crawlDelay, Integer ceiling) {

    /**
     * No caps.
     */
    public static final Caps NONE = new Caps(null, null, null, null);

    /**
     * Checks caps.
     *
     * @param atOnce     the most attempts at once the text declares, or {@code null}
     * @param minSpacing the least time between two starts the text declares, or {@code null}
     * @param crawlDelay the {@code crawl-delay} of the host, or {@code null}
     * @param ceiling    the most at once remembered for the host, or {@code null}
     * @throws IllegalArgumentException when a number is below 1 or a duration is negative
     */
    public Caps {
        positive(atOnce, "at once");
        positive(ceiling, "ceiling");
        notNegative(minSpacing, "spacing");
        notNegative(crawlDelay, "crawl-delay");
    }

    /**
     * The most attempts at once the caps allow.
     *
     * @return the lower of {@link #atOnce()} and {@link #ceiling()}, or {@link Integer#MAX_VALUE} when neither is set
     */
    int mostAtOnce() {
        return Math.min(orMax(atOnce), orMax(ceiling));
    }

    /**
     * The least time between two starts the caps allow.
     *
     * @return the longer of {@link #minSpacing()} and {@link #crawlDelay()}, in nanoseconds; 0 when neither is set
     */
    long leastSpacingNanos() {
        return Math.max(nanos(minSpacing), nanos(crawlDelay));
    }

    private static int orMax(Integer value) {
        return value == null ? Integer.MAX_VALUE : value;
    }

    private static long nanos(Duration value) {
        return value == null ? 0 : value.toNanos();
    }

    private static void positive(Integer value, String name) {
        if (value != null && value < 1) {
            throw new IllegalArgumentException("The " + name + " of a host's caps is at least 1, not " + value);
        }
    }

    private static void notNegative(Duration value, String name) {
        if (value != null && value.isNegative()) {
            throw new IllegalArgumentException("The " + name + " of a host's caps is not negative: " + value);
        }
    }
}
