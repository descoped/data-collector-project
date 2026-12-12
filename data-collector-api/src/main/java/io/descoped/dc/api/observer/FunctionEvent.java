package io.descoped.dc.api.observer;

import java.util.UUID;

/**
 * A function or a step of a specification, as one worker runs it.
 *
 * @param workerId the id of the worker that runs it
 * @param kind     its kind: {@code Feed}, the method of a request ({@code Get}, {@code Post}, {@code Put} or
 *                 {@code Delete}) or {@code Items}
 * @param function the id of the function
 */
public record FunctionEvent(UUID workerId, String kind, String function) {
}
