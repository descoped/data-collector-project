package io.descoped.dc.core.limits;

import java.util.Objects;

/**
 * What one run's text says of one host (its {@code limits} or {@code limits for} block): the caps the limiter never
 * passes, where it starts the host when it has no state for it yet, and how the host speaks.
 *
 * @param caps      the caps the text declares
 * @param startWith the limit at once the host starts at ({@code start with n at once}), or {@code null} for dc's
 *                  start: the cap at once the text declares, or else the run's places
 * @param signals   how the host says it is busy or has blocked dc
 */
public record HostRules(Caps caps, Integer startWith, Signals signals) {

    /**
     * Nothing said of the host.
     */
    public static final HostRules NONE = new HostRules(Caps.NONE, null, Signals.NONE);

    /**
     * Checks the rules.
     *
     * @param caps      the caps
     * @param startWith the start, or {@code null}
     * @param signals   the signals
     * @throws NullPointerException     when the caps or the signals are {@code null}
     * @throws IllegalArgumentException when the start is under 1
     */
    public HostRules {
        Objects.requireNonNull(caps, "caps");
        Objects.requireNonNull(signals, "signals");
        if (startWith != null && startWith < 1) {
            throw new IllegalArgumentException("A host starts at 1 at once or more, not " + startWith);
        }
    }

    /**
     * Where a gate made for the host starts: the start the text says, at most its cap at once; else its cap at once;
     * else the run's places.
     *
     * @param places the run's places
     * @return the limit at once to start at
     */
    public int start(int places) {
        if (startWith != null) {
            return caps.atOnce() == null ? startWith : Math.min(startWith, caps.atOnce());
        }
        return caps.atOnce() != null ? caps.atOnce() : Math.max(1, places);
    }
}
