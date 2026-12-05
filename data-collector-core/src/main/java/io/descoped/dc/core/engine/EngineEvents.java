package io.descoped.dc.core.engine;

import java.time.Duration;

/**
 * What the engine tells about a run while it runs, as plain values. A function is named by its kind and its id, as
 * the model has them: the kind of a request function is its method ({@code Get}, {@code Post}, {@code Put},
 * {@code Delete}), and that of a paginate is {@code Paginate}. A URL is masked ({@code Masking.url}) before it is
 * told, so an event never carries a secret of a URL's query or user. Every method does nothing by default. An
 * implementation is called from the run's threads, at once, so it must be safe for threads, and it must not throw.
 */
public interface EngineEvents {

    /**
     * Events that go nowhere.
     */
    EngineEvents NONE = new EngineEvents() {
    };

    /**
     * A paginate started.
     *
     * @param paginate  the id of the paginate
     * @param readAhead its read-ahead
     */
    default void paginateStarted(String paginate, int readAhead) {
    }

    /**
     * A page of a paginate started.
     *
     * @param paginate the id of the paginate
     */
    default void pageStarted(String paginate) {
    }

    /**
     * The steps of a page are done without a failure, and every page before it is complete; its items may still run.
     *
     * @param paginate the id of the paginate
     */
    default void pageStepsDone(String paginate) {
    }

    /**
     * A page is complete: its items are done, and it is written when it is kept.
     *
     * @param paginate the id of the paginate
     */
    default void pageComplete(String paginate) {
    }

    /**
     * The items of a page of a paginate are counted.
     *
     * @param paginate the id of the paginate
     * @param count    how many
     */
    default void positionsExpected(String paginate, int count) {
    }

    /**
     * Positions of a page of a paginate were released by the writer of the stream.
     *
     * @param paginate the id of the paginate
     * @param count    how many
     */
    default void positionsCompleted(String paginate, int count) {
    }

    /**
     * An item started.
     *
     * @param kind     the kind of the step it is an item of ({@code Items})
     * @param function the id of the function the step is in
     */
    default void itemStarted(String kind, String function) {
    }

    /**
     * An attempt of a request failed: no answer in time, no answer at all, or an answer its {@code accept} refused.
     *
     * @param kind     the kind of the request's function
     * @param function the id of the function
     * @param attempt  the attempt's number, from 1
     */
    default void attemptFailed(String kind, String function, int attempt) {
    }

    /**
     * A request is tried again after a failed attempt.
     *
     * @param url     the URL, masked
     * @param attempt the number of the attempt that failed, from 1
     */
    default void requestRetried(String url, int attempt) {
    }

    /**
     * A request ended after its attempts: it was answered, or every attempt failed.
     *
     * @param kind     the kind of the request's function
     * @param function the id of the function
     * @param duration how long the attempts took
     */
    default void requestDone(String kind, String function, Duration duration) {
    }

    /**
     * A {@code get} failed: its request, or a step of its function that ran on its thread. A failure of one of its
     * items is not its own.
     *
     * @param url     the URL, masked, or an empty text when it was not filled in yet
     * @param failure the failure
     */
    default void getFailed(String url, Throwable failure) {
    }

    /**
     * The writer of the stream released positions that items stored, in order: each is published, or discarded when
     * an earlier run committed it.
     *
     * @param topic the topic
     * @param first the first position
     * @param last  the last position
     */
    default void positionsReleased(String topic, String first, String last) {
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
