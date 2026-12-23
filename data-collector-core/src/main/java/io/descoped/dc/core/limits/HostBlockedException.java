package io.descoped.dc.core.limits;

import io.descoped.dc.api.error.RunFailedException;

import java.io.Serial;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * A request to a host that has blocked dc: it is not sent while the block holds. The message names the host, why and
 * when the block ends, never a URL with its query, a header or a body. A request whose units of a budget of the host
 * would not come free in time ends the run's work on the host the same way ({@link HostBudgetSpentException}). It is a
 * {@link RunFailedException}, so an application that finds none of core's classes in its module graph still finds this
 * failure among the causes of a run.
 */
public sealed class HostBlockedException extends RunFailedException permits HostBudgetSpentException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String host;

    /**
     * A request refused because of a block.
     *
     * @param host  the host, in lower case
     * @param why   why the host was blocked, such as {@code a cf-mitigated header}
     * @param last  whether the block ends the run's work on the host
     * @param until when the block's cool-down ends, or {@code null} when it ends the run's work on the host
     */
    public HostBlockedException(String host, String why, boolean last, Instant until) {
        String holds;
        if (last) {
            holds = ", and it stays active for the rest of the run";
        } else {
            holds = until == null ? "" : ", until " + until.truncatedTo(ChronoUnit.SECONDS);
        }
        super("The host " + host + " blocked dc (" + why + "): its requests are not sent while the block is active"
                + holds);
        this.host = host;
    }

    /**
     * A request refused with a message of its own.
     *
     * @param host    the host, in lower case
     * @param message the message, which names no URL with its query, header or body
     */
    protected HostBlockedException(String host, String message) {
        super(message);
        this.host = host;
    }

    /**
     * The host that blocked dc.
     *
     * @return the host, in lower case
     */
    public String host() {
        return host;
    }
}
