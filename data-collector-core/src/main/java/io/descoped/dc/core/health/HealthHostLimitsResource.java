package io.descoped.dc.core.health;

import io.descoped.dc.api.health.HealthRenderPriority;
import io.descoped.dc.api.health.HealthResource;

import java.util.Deque;
import java.util.Map;
import java.util.Optional;

/**
 * The health resource {@code host-limits}: each host the server's tasks reach, by its name alone, with what the host
 * limiter holds for it: the most requests at once, those in flight and waiting, the spacing between two starts, how
 * long it is still paused, the block in force with why, the tasks whose work on the host its blocks ended, and the
 * ceiling a block left; and each host the store of host state keeps that the limiter has no gate for, marked as
 * stored. Each host is a {@link io.descoped.dc.core.executor.HostStatus}. No URL, no header and no body.
 */
@HealthRenderPriority(priority = 25)
public class HealthHostLimitsResource implements HealthResource {

    /**
     * Creates the resource; it reads the host limiters of the JVM, which the server's tasks share.
     */
    public HealthHostLimitsResource() {
        // no state of its own
    }

    @Override
    public Optional<Boolean> isUp() {
        return Optional.empty();
    }

    @Override
    public String name() {
        return "host-limits";
    }

    @Override
    public boolean isList() {
        return true;
    }

    @Override
    public boolean canRender(Map<String, Deque<String>> queryParams) {
        return true;
    }

    @Override
    public Object resource() {
        return HostLimits.hosts();
    }
}
