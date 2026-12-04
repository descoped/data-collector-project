package io.descoped.dc.core.engine;

import java.time.Duration;

/**
 * What the engine tells about a run while it runs: the run's start and end, each request sent and answered, each
 * page done and each item done, and each resume mark read. Every method does nothing by default. An implementation
 * is called from the run's threads, at once, so it must be safe for threads, and it must not throw.
 */
interface EngineEvents {

    /**
     * Events that go nowhere.
     */
    EngineEvents NONE = new EngineEvents() {
    };

    /**
     * The run started.
     */
    default void runStarted() {
    }

    /**
     * The run ended.
     *
     * @param failure what ended it, or {@code null} when it completed
     */
    default void runEnded(Throwable failure) {
    }

    /**
     * A request was sent, once for each attempt.
     *
     * @param url the URL, which may hold a secret in its query
     */
    default void requestSent(String url) {
    }

    /**
     * A request was answered, or failed, after its attempts.
     *
     * @param url      the URL, which may hold a secret in its query
     * @param status   the status of the answer, or -1 when no answer came
     * @param duration how long the attempts took
     */
    default void requestAnswered(String url, int status, Duration duration) {
    }

    /**
     * A page of a paginate is done: its items are done and the page is written, when it is kept.
     *
     * @param paginate the id of the paginate
     * @param index    the page's number in the run, from 0
     */
    default void pageDone(String paginate, int index) {
    }

    /**
     * An item is done: its steps ran.
     *
     * @param position the item's position
     */
    default void itemDone(String position) {
    }

    /**
     * A resume mark was read from the content store.
     *
     * @param topic    the topic
     * @param position the last position, or {@code null} when the topic has none
     */
    default void positionRead(String topic, String position) {
    }
}
