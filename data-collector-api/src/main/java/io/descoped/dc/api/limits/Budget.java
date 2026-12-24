package io.descoped.dc.api.limits;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * What a {@link HostStateStore} keeps under one budget key: the state of the host ({@link StoredHost}: what the host
 * limiter learned of it, the ceiling a block left, a block in force) and the leases of the instances of dc that share
 * the host's budget ({@link Lease}). A store keeps both as they are given; the host limiter decides what they mean.
 *
 * @param state  the state, or {@code null} when the store keeps none (or one in a form this dc does not read)
 * @param leases the leases, one per instance, in the order they are kept
 */
public record Budget(StoredHost state, List<Lease> leases) {

    /**
     * Nothing kept.
     */
    public static final Budget EMPTY = new Budget(null, List.of());

    /**
     * Checks the budget.
     *
     * @throws NullPointerException     when the leases or one of them is {@code null}
     * @throws IllegalArgumentException when two leases are of one instance
     */
    public Budget {
        leases = List.copyOf(leases);
        Set<String> instances = new HashSet<>();
        for (Lease lease : leases) {
            if (!instances.add(lease.instance())) {
                throw new IllegalArgumentException("Two leases of the same instance");
            }
        }
    }

    /**
     * The lease of an instance.
     *
     * @param instance the instance
     * @return its lease, or empty
     */
    public Optional<Lease> lease(String instance) {
        return leases.stream().filter(lease -> lease.instance().equals(instance)).findFirst();
    }
}
