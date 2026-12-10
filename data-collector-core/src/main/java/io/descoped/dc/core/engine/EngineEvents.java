package io.descoped.dc.core.engine;

import io.descoped.dc.api.observer.LimitWindow;

import java.time.Duration;

/**
 * What the engine tells about a run while it runs, as plain values. A function is named by its kind and its id, as
 * the model has them: the kind of a request function is its method ({@code Get}, {@code Post}, {@code Put},
 * {@code Delete}), and that of a feed is {@code Feed}; the request of a page of a feed is a {@code Get} of the feed's
 * id. A URL is masked ({@code Masking.url}) before it is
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
     * A feed started.
     *
     * @param feed      the id of the feed
     * @param readAhead the read-ahead of the run
     */
    default void feedStarted(String feed, int readAhead) {
    }

    /**
     * A page of a feed started.
     *
     * @param feed the id of the feed
     */
    default void pageStarted(String feed) {
    }

    /**
     * The steps of a page are done without a failure, and every page before it is complete; its items may still run.
     *
     * @param feed the id of the feed
     */
    default void pageStepsDone(String feed) {
    }

    /**
     * A page is complete: its items are done, and it is written when it is kept.
     *
     * @param feed the id of the feed
     */
    default void pageComplete(String feed) {
    }

    /**
     * The items of a page of a feed are counted.
     *
     * @param feed  the id of the feed
     * @param count how many
     */
    default void positionsExpected(String feed, int count) {
    }

    /**
     * Positions of a page of a feed were released by the writer of the stream.
     *
     * @param feed  the id of the feed
     * @param count how many
     */
    default void positionsCompleted(String feed, int count) {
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
     * The most attempts at once to a host changed, from an answer of the host; a change the caps of the runs make is
     * not told.
     *
     * @param host the host, by its name alone
     * @param from the limit before
     * @param to   the limit now
     * @param why  why, in words that hold no URL, header or body
     */
    default void limitChanged(String host, int from, int to, String why) {
    }

    /**
     * A window of the host limiter ended: what it saw and the limit and spacing from its end.
     *
     * @param host   the host, by its name alone
     * @param window the window
     */
    default void limitWindowEnded(String host, LimitWindow window) {
    }

    /**
     * A host is paused: no attempt to it starts for a while.
     *
     * @param host the host, by its name alone
     * @param wait how long from now
     * @param why  why
     */
    default void hostPaused(String host, Duration wait, String why) {
    }

    /**
     * A host blocked dc: its requests fail at once while the block holds.
     *
     * @param host the host, by its name alone
     * @param why  why
     * @param last whether the block holds for the rest of the run
     */
    default void hostBlocked(String host, String why, boolean last) {
    }

    /**
     * An attempt waits for the units of a budget of the host to come free.
     *
     * @param host the host, by its name alone
     * @param wait how long it waits at most, as the budget says now
     * @param what the budget, in words
     */
    default void hostBudgetWaited(String host, Duration wait, String what) {
    }

    /**
     * A budget of the host ended the run's work there.
     *
     * @param host the host, by its name alone
     * @param what the budget, in words
     */
    default void hostBudgetEnded(String host, String what) {
    }

    /**
     * A failed attempt was not tried again: the host's retry budget is spent, or it blocked dc.
     *
     * @param host the host, by its name alone
     */
    default void retryRefused(String host) {
    }
}
