package io.descoped.dc.api.observer;

import java.util.UUID;

/**
 * A position of a topic, as one worker sees it.
 *
 * @param workerId the id of the worker
 * @param topic    the topic
 * @param position the position, or {@code null} when the topic has none
 */
public record PositionEvent(UUID workerId, String topic, String position) {
}
