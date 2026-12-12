package io.descoped.dc.api.observer;

import java.time.Duration;
import java.time.Instant;

/**
 * Observes the engine. A provider is registered as a service of this interface ({@code provides} in its module, and
 * {@code META-INF/services}); the engine calls every provider it finds, and the observers added to it for a while,
 * such as the health monitor of a running worker.
 * <p>
 * The engine calls an observer synchronously, on the thread that does the work, so an observer must not block. A
 * {@link RuntimeException} an observer throws is logged and never fails the engine; an {@link Error} is not caught.
 * Every method does nothing by default, so a
 * provider overrides what it needs.
 * <p>
 * The events carry no bodies and no request headers. The one with settings is the start of a run
 * ({@link RunEvent}): the HTTP timeouts, the number of items the run works on at once, the name of its certificate
 * bundle and the specification's headers, with the values of secret headers masked, as the health output shows them.
 * The worker, run, function and position events carry the worker's id, so that an observer can tell the workers of
 * one JVM apart; the request and content events do not.
 */
public interface EngineObserver {

    /**
     * A worker starts.
     *
     * @param worker the worker
     */
    default void workerStarted(WorkerEvent worker) {
    }

    /**
     * A worker finished.
     *
     * @param worker the worker
     * @param status how it ended: {@code COMPLETED}, {@code CANCELED} or {@code FAILED}
     */
    default void workerFinished(WorkerEvent worker, String status) {
    }

    /**
     * A worker's run starts: every worker observer has started, and the run is set up.
     *
     * @param run the run
     */
    default void runStarted(RunEvent run) {
    }

    /**
     * A worker's run ended: its start function returned or failed, and its outcome is known; nothing the run started
     * still runs. The worker then closes what it opened and tells its worker observers, and
     * {@link #workerFinished(WorkerEvent, String)} comes last. Told also when the run did not start, because a worker
     * observer's start threw.
     *
     * @param worker  the worker
     * @param status  how it ended: {@code COMPLETED}, {@code CANCELED} or {@code FAILED}
     * @param ended   when it ended
     * @param failure what the run threw, or {@code null} when it completed
     */
    default void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
    }

    /**
     * An HTTP request is sent.
     *
     * @param request the request
     * @return the observation of the request, closed when it is answered or fails
     */
    default RequestObservation requestStarted(RequestEvent request) {
        return RequestObservation.NONE;
    }

    /**
     * A request failed and is tried again.
     *
     * @param request the request
     * @param attempt the attempt that failed, from 1
     */
    default void requestRetried(RequestEvent request, int attempt) {
    }

    /**
     * An attempt to send the request of a function failed: no response, or one it does not accept. Told for each
     * failed attempt, the last one too, before {@link #requestRetried(RequestEvent, int)}.
     *
     * @param operation the function, by the method of its request and its id
     * @param attempt   the attempt that failed, from 1
     */
    default void attemptFailed(FunctionEvent operation, int attempt) {
    }

    /**
     * The request of a function completed: it was answered, or its last attempt failed.
     *
     * @param operation the function, by the method of its request and its id
     * @param duration  how long its attempts took, together
     */
    default void requestCompleted(FunctionEvent operation, Duration duration) {
    }

    /**
     * A GET step failed: its request could not be sent, or its response was not accepted.
     *
     * @param request the request of the step
     * @param failure what the step threw
     */
    default void operationFailed(RequestEvent request, Throwable failure) {
    }

    /**
     * A feed completed the steps of a page.
     *
     * @param feed the feed
     */
    default void pageCompleted(FunctionEvent feed) {
    }

    /**
     * A feed starts.
     *
     * @param feed      the feed
     * @param readAhead the read-ahead of the run: the number of pending positions below which it fetches the next page
     */
    default void feedStarted(FunctionEvent feed, int readAhead) {
    }

    /**
     * A feed starts to fetch a page.
     *
     * @param feed the feed
     */
    default void pageStarted(FunctionEvent feed) {
    }

    /**
     * Every entry of a page a feed completed has completed; told after {@link #pageCompleted(FunctionEvent)}, and not
     * when an entry failed.
     *
     * @param feed the feed
     */
    default void pageEntriesCompleted(FunctionEvent feed) {
    }

    /**
     * A page of a feed expects positions: the entries it splits into.
     *
     * @param feed  the feed
     * @param count the number of positions
     */
    default void positionsExpected(FunctionEvent feed, int count) {
    }

    /**
     * Positions of a feed's pages completed: they were released in order and published.
     *
     * @param feed  the feed
     * @param count the number of positions
     */
    default void positionsCompleted(FunctionEvent feed, int count) {
    }

    /**
     * The steps of one item started.
     *
     * @param parallel the step that split the items, by its kind ({@code Items}) and the id of its function
     */
    default void entryFannedOut(FunctionEvent parallel) {
    }

    /**
     * The content store adds a page document.
     *
     * @param content the topic
     * @return the observation, closed when the document is added or adding it fails
     */
    default Observation addingPage(ContentEvent content) {
        return Observation.NONE;
    }

    /**
     * The content store buffered the document of a page entry.
     *
     * @param content the topic
     */
    default void entryBuffered(ContentEvent content) {
    }

    /**
     * The content store buffered a document.
     *
     * @param content the topic
     */
    default void documentBuffered(ContentEvent content) {
    }

    /**
     * The content store publishes positions.
     *
     * @param content   the topic
     * @param positions the number of positions
     * @return the observation, closed when they are published or publishing fails
     */
    default Observation publishing(ContentEvent content, int positions) {
        return Observation.NONE;
    }

    /**
     * A worker released positions of its topic, in order, and published them; an earlier run's positions are
     * released without being written again.
     *
     * @param first the first position released
     * @param last  the last position released
     */
    default void positionsReleased(PositionEvent first, PositionEvent last) {
    }

    /**
     * The most requests in flight at once to a host changed: the host limiter learned that the host takes more, or
     * cut on a sign that it is busy or slow. Only what an answer of the host made is told: a change that the caps of
     * the tasks on the host make (what they declare, their threads) is not.
     *
     * @param host the host
     * @param from the limit before
     * @param to   the limit now
     * @param why  why, in words that hold no URL, header or body
     */
    default void limitChanged(HostEvent host, int from, int to, String why) {
    }

    /**
     * A window of the host limiter ended: the answers it judged, their latency against the host's baseline, and the
     * limit and spacing from its end. Told once per window, through a run on the host: the run whose attempt, answer,
     * join or leave ended it, or, for a window that ended while no run was there to tell (a renewal of the lease of
     * instances that share a host), the run of the next of them, so a window may be told later than it ended.
     *
     * @param host   the host
     * @param window the window
     */
    default void limitWindowEnded(HostEvent host, LimitWindow window) {
    }

    /**
     * A host is paused: no request to it starts until then (its {@code Retry-After}).
     *
     * @param host  the host
     * @param until when the pause ends
     * @param why   why
     */
    default void hostPaused(HostEvent host, Instant until, String why) {
    }

    /**
     * A host blocked dc: its requests are not sent while the block holds.
     *
     * @param host the host
     * @param why  why
     * @param last whether the block holds for the rest of the run
     */
    default void hostBlocked(HostEvent host, String why, boolean last) {
    }

    /**
     * A request waits for the units of a budget of its host to come free ({@code budget n per window}).
     *
     * @param host the host
     * @param wait how long it waits at most, as the budget says when it starts to wait; zero when it waits for the
     *             answers in flight
     * @param what the budget, in words: {@code its budget per 1h}
     */
    default void hostBudgetWaited(HostEvent host, Duration wait, String what) {
    }

    /**
     * A budget of a host ended the run's work there: a request's units would not come free within
     * {@code data.collector.limits.budget-wait}, or its cost is above the budget. Every later request of the run to the
     * host fails at once.
     *
     * @param host the host
     * @param what the budget, in words
     */
    default void hostBudgetEnded(HostEvent host, String what) {
    }

    /**
     * A failed request was not tried again: the host's retry budget is spent, or it blocked dc.
     *
     * @param host the host
     */
    default void retryRefused(HostEvent host) {
    }
}
