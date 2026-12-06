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
 * stored. No URL, no header and no body.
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

    /**
     * A host as the health shows it.
     *
     * @param host          the host's name
     * @param limit         the most requests at once
     * @param inFlight      the requests in flight
     * @param waiting       the requests waiting for a place or a start time
     * @param spacingMillis the time between two starts, in milliseconds
     * @param pauseMillis   how long the host is still paused, in milliseconds; 0 when it is not
     * @param block         the block in force, or {@code null}
     * @param tasks         the runs that use the host
     * @param tasksEnded    those of them whose work on the host its blocks ended
     *                      ({@code data.collector.limits.blocks-per-run}): every request of theirs to it fails at once
     * @param ceiling       the most requests at once a block left, until it rises again
     *                      ({@code data.collector.limits.forget}), or {@code null} for none
     * @param stored        whether this is what the store of host state keeps of a host the limiter has no gate for in
     *                      memory: nothing in flight, no task
     * @param share         this instance's share of the host's requests at once, when instances of dc share a store of
     *                      host state: {@code 0} while it holds no part, {@code null} when it holds the whole (or only
     *                      the rate is divided)
     * @param instances     the instances of dc that hold a lease on the host's budget, this one included (1 alone; 0
     *                      for a host only stored)
     * @param fallback      whether this instance could not renew its lease and holds the safe share, one at once
     */
    public record Host(String host, int limit, int inFlight, int waiting, long spacingMillis, long pauseMillis,
                       Block block, int tasks, int tasksEnded, Integer ceiling, boolean stored, Integer share,
                       int instances, boolean fallback) {
    }

    /**
     * A block in force.
     *
     * @param why          what it was told by: {@code BLOCKED} (a challenge or a stub page) or {@code REFUSED}
     * @param endsInMillis how long until its cool-down ends, in milliseconds
     * @param count        the how many-th block of the host
     */
    public record Block(String why, long endsInMillis, int count) {
    }
}
