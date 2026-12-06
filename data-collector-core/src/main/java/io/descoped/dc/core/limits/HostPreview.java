package io.descoped.dc.core.limits;

/**
 * The limits that would hold for a host if a run joined it now, as a dry run shows them: no URL, no header, no body.
 *
 * @param host    the host, in lower case
 * @param caps    the caps of the host: the run's combined with those of the runs on it now, the strictest of each
 * @param start   where a gate made for the host would start, or {@code null} when the limiter has state for it already
 *                (its limit is in the state)
 * @param signals how the run would read the answers of the host
 * @param state   what the limiter holds for the host now, or {@code null} when it has no state for it
 */
public record HostPreview(String host, Caps caps, Integer start, Signals signals, HostState state) {
}
