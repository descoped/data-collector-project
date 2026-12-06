package io.descoped.dc.core.limits;

/**
 * What an answer of a host was, as the limiter reads it. The fetch decides the kind from the answer; the controller
 * decides what it does. A slow answer is not a kind of its own: the latency of a window of answers is classed by
 * {@link Latency}.
 */
public enum Outcome {

    /**
     * Status 2xx, 3xx, 404 or 410, or a fetch without a status that succeeded: counts toward a clean window.
     */
    OK,

    /**
     * Status 429, or 503 with {@code Retry-After}: the host is paused until then, and the limit halved.
     */
    BUSY_TOLD,

    /**
     * Status 429 or 503 without {@code Retry-After}, 500, 502, 504, a timeout, a connection reset or refused: the limit
     * is cut by 0.7.
     */
    BUSY,

    /**
     * Status 401 or 403: on a host that answered before, the third in one window is a block.
     */
    REFUSED,

    /**
     * A challenge or a stub page instead of the content: a block.
     */
    BLOCKED,

    /**
     * Another 4xx: the request's fault, not the host's word on dc; no effect on the limiter.
     */
    OTHER
}
