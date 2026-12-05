package io.descoped.dc.api.observer;

import java.util.UUID;

/**
 * A function or a step of a specification, as one worker runs it.
 *
 * @param workerId the id of the worker that runs it
 * @param type     its kind: {@code Paginate}, the method of a request ({@code Get}, {@code Post}, {@code Put} or
 *                 {@code Delete}) or {@code Items}
 * @param id       the id of the function
 */
public record NodeEvent(UUID workerId, String type, String id) {
}
