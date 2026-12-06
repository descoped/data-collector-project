package io.descoped.dc.core.health;

import io.descoped.dc.api.health.HealthRenderPriority;
import io.descoped.dc.api.health.HealthResource;

import java.util.Deque;
import java.util.Map;
import java.util.Optional;

/**
 * The health resource {@code host-state-store}: the store the host limiter keeps what it learned of each host in
 * ({@code local}, the server's LMDB, {@code memory}, or a provider's, such as {@code postgres}), the hosts it keeps,
 * and the reads and writes of it that failed (each logged at WARN; the limiter went on in memory); for a store that
 * instances of dc share, whether it is reached and how many hosts hold the safe share. No host name, no URL.
 */
@HealthRenderPriority(priority = 26)
public class HealthHostStateStoreResource implements HealthResource {

    /**
     * Creates the resource; it reads the host limiters of the JVM, which the server's tasks share.
     */
    public HealthHostStateStoreResource() {
        // no state of its own
    }

    @Override
    public Optional<Boolean> isUp() {
        return Optional.empty();
    }

    @Override
    public String name() {
        return "host-state-store";
    }

    @Override
    public boolean isList() {
        return false;
    }

    @Override
    public boolean canRender(Map<String, Deque<String>> queryParams) {
        return true;
    }

    @Override
    public Object resource() {
        return HostLimits.store();
    }

    /**
     * The store as the health shows it.
     *
     * @param store     its name: {@code local}, {@code memory}, or a provider's such as {@code postgres}
     * @param hosts     the hosts it keeps, or -1 when they cannot be counted
     * @param failures  the reads and writes of it that failed since the server started
     * @param shared    whether instances of dc share it, and so the budget of each host, through leases
     * @param reachable whether the last renewal of a lease reached it ({@code true} when it is not shared)
     * @param fallback  the hosts whose lease this instance could not renew: each holds the safe share, one at once
     * @param egress    the egress this instance sends from ({@code data.collector.limits.egress}), or empty
     */
    public record Store(String store, int hosts, long failures, boolean shared, boolean reachable, int fallback,
                        String egress) {
    }
}
