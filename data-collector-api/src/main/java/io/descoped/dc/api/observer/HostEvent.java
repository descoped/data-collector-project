package io.descoped.dc.api.observer;

import java.util.UUID;

/**
 * A host as the host limiter tells of it: by its name alone, never a URL, and the worker whose request made the
 * limiter decide. The limiter of a host is shared by every worker that reaches it, so what it decides holds for all of
 * them.
 *
 * @param workerId the id of the worker
 * @param host     the host's name, in lower case
 */
public record HostEvent(UUID workerId, String host) {
}
