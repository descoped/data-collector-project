package io.descoped.dc.core.health;

import io.descoped.dc.api.health.HealthRenderPriority;
import io.descoped.dc.api.health.HealthResource;
import io.descoped.dc.core.limits.HostLimiters;
import io.descoped.dc.core.limits.HostState;

import java.util.Deque;
import java.util.Map;
import java.util.Optional;

/**
 * The health resource {@code host-limits}: each host the server's tasks reach, by its name alone, with what the host
 * limiter holds for it: the most requests at once, those in flight and waiting, the spacing between two starts, how
 * long it is still paused, the block in force with why, and the tasks whose work on the host its blocks ended. No
 * URL, no header and no body.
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
        return HostLimiters.shared().hosts().stream().map(HealthHostLimitsResource::host).toList();
    }

    private static Host host(HostState state) {
        HostState.BlockState block = state.block();
        return new Host(state.host(), state.limit(), state.inFlight(), state.waiting(), state.spacing().toMillis(),
                state.pause().toMillis(), block == null ? null
                : new Block(block.why(), block.endsIn().toMillis(), block.count()), state.runs(), state.ended());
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
     */
    public record Host(String host, int limit, int inFlight, int waiting, long spacingMillis, long pauseMillis,
                       Block block, int tasks, int tasksEnded) {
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
