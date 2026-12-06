package io.descoped.dc.core.limits;

import java.io.Serial;

/**
 * A request to a host that has blocked dc: it is not sent while the block holds. The message names the host and why,
 * never a URL with its query, a header or a body.
 */
public final class HostBlockedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    private final String host;

    /**
     * A request refused because of a block.
     *
     * @param host the host, in lower case
     * @param why  why the host was blocked, such as {@code a cf-mitigated header}
     * @param last whether the block ends the run's work on the host
     */
    public HostBlockedException(String host, String why, boolean last) {
        super("The host " + host + " blocked dc (" + why + "): its requests are not sent while the block holds"
                + (last ? ", and it holds for the rest of the run" : ""));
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
