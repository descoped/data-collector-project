package io.descoped.dc.core.health;

import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.HostState;

import java.util.List;
import java.util.Optional;

/**
 * The host limiter of the JVM, which the server's tasks share, as an operator sees it and acts on it: each host's
 * state by its name alone ({@link HealthHostLimitsResource.Host}), and the block of a host cleared. No URL, no header
 * and no body.
 */
public final class HostLimits {

    private HostLimits() {
    }

    /**
     * Each host the limiter holds now, by name.
     *
     * @return the hosts
     */
    public static List<HealthHostLimitsResource.Host> hosts() {
        return HostLimiters.shared().hosts().stream().map(HostLimits::view).toList();
    }

    /**
     * One host.
     *
     * @param host the host's name, in any case
     * @return its state, or empty when the limiter holds nothing for it
     */
    public static Optional<HealthHostLimitsResource.Host> host(String host) {
        return HostLimiters.shared().host(host).map(HostLimits::view);
    }

    /**
     * Ends the block in force of a host, as its cool-down would: the next attempt probes it at 1 at once. Logged at
     * INFO.
     *
     * @param host the host's name, in any case
     * @return whether a block was in force and is ended
     */
    public static boolean clearBlock(String host) {
        return HostLimiters.shared().clearBlock(host);
    }

    /**
     * A host's state as the health and the endpoints show it.
     *
     * @param state the state
     * @return the view
     */
    static HealthHostLimitsResource.Host view(HostState state) {
        HostState.BlockState block = state.block();
        return new HealthHostLimitsResource.Host(state.host(), state.limit(), state.inFlight(), state.waiting(),
                state.spacing().toMillis(), state.pause().toMillis(), block == null ? null
                : new HealthHostLimitsResource.Block(block.why(), block.endsIn().toMillis(), block.count()),
                state.runs(), state.ended());
    }
}
