package io.descoped.dc.api.model.api;

import io.descoped.dc.api.model.Value;

import java.util.Objects;

/**
 * A <code>limits for "origin"</code> block of the source: what another host that a run reaches allows, and how it
 * speaks (a host of files, a CDN, the token endpoint of a login).
 *
 * @param origin the origin, {@code http://} or {@code https://}, a host and an optional port, which may read the
 *               specification's parameters; the limits hold for its host
 * @param limits what the host allows
 */
public record LimitsFor(Value origin, Limits limits) {

    /**
     * Creates the block.
     *
     * @param origin the origin
     * @param limits what its host allows
     * @throws NullPointerException if a part is {@code null}
     */
    public LimitsFor {
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(limits, "limits");
    }

    /**
     * The limits, without the origin, which may hold a secret.
     *
     * @return the text for a log or a message
     */
    @Override
    public String toString() {
        return "LimitsFor[" + limits + "]";
    }
}
