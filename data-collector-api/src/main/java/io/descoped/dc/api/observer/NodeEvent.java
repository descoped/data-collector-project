package io.descoped.dc.api.observer;

import java.util.UUID;

/**
 * A node of a specification, as one worker runs it.
 *
 * @param workerId the id of the worker that runs the node, or {@code null} for a node run outside a worker's context
 * @param type     the node's type, the simple name of its interface, such as {@code Get} or {@code Paginate}
 * @param id       the node's id, or {@code null} for a node without one
 */
public record NodeEvent(UUID workerId, String type, String id) {
}
