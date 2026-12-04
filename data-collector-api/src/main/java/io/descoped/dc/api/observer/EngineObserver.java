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
 * ({@link RunEvent}): the HTTP timeouts, the size of the worker's pool, the name of its certificate bundle and the
 * specification's headers, with the values of secret headers masked, as the health output shows them.
 * The worker, run, node and position events carry the worker's id, so that an observer can tell the workers of one
 * JVM apart; the request and content events do not.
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
     * A worker's run ended: its start node returned or failed, and its outcome is known. The worker then closes what
     * it opened and tells its worker observers, and {@link #workerFinished(WorkerEvent, String)} comes last. Told
     * also when the run did not start, because a worker observer's start threw. A run that failed or was cancelled
     * ends while tasks of its pool may still be at work: their events (a request that completes, an attempt that
     * fails, positions that complete) can come after this one, until the pool has stopped, which is before
     * {@code workerFinished}.
     *
     * @param worker  the worker
     * @param status  how it ended: {@code COMPLETED}, {@code CANCELED} or {@code FAILED}
     * @param ended   when it ended
     * @param failure what the run threw, or {@code null} when it completed
     */
    default void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
    }

    /**
     * A node starts to execute.
     *
     * @param node the node
     * @return the observation of the execution, closed when it ends
     */
    default Observation nodeStarted(NodeEvent node) {
        return Observation.NONE;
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
     * An attempt to send the request of an HTTP node failed: no response, or one its validators refused. Told for
     * each failed attempt, the last one too, before {@link #requestRetried(RequestEvent, int)}.
     *
     * @param operation the HTTP node
     * @param attempt   the attempt that failed, from 1
     */
    default void attemptFailed(NodeEvent operation, int attempt) {
    }

    /**
     * The request of an HTTP node completed: it was answered, or its last attempt failed.
     *
     * @param operation the HTTP node
     * @param duration  how long its attempts took, together
     */
    default void requestCompleted(NodeEvent operation, Duration duration) {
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
     * A paginate node completed a page.
     *
     * @param paginate the paginate node
     */
    default void pageCompleted(NodeEvent paginate) {
    }

    /**
     * A paginate node starts.
     *
     * @param paginate          the paginate node
     * @param prefetchThreshold the number of pending positions below which it fetches the next page
     */
    default void paginateStarted(NodeEvent paginate, int prefetchThreshold) {
    }

    /**
     * A paginate node starts to fetch a page.
     *
     * @param paginate the paginate node
     */
    default void pageStarted(NodeEvent paginate) {
    }

    /**
     * Every entry of a page a paginate node completed has completed; told after
     * {@link #pageCompleted(NodeEvent)}, and not when an entry failed.
     *
     * @param paginate the paginate node
     */
    default void pageEntriesCompleted(NodeEvent paginate) {
    }

    /**
     * A page of a paginate node expects positions: the entries it splits into.
     *
     * @param paginate the paginate node
     * @param count    the number of positions
     */
    default void positionsExpected(NodeEvent paginate, int count) {
    }

    /**
     * Positions of a paginate node's pages completed: they were released in order and published.
     *
     * @param paginate the paginate node
     * @param count    the number of positions
     */
    default void positionsCompleted(NodeEvent paginate, int count) {
    }

    /**
     * A parallel node started the steps of one entry.
     *
     * @param parallel the parallel node
     */
    default void entryFannedOut(NodeEvent parallel) {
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
     * A worker read the last position of a topic from the content store, such as for an expression that resumes
     * where an earlier run ended.
     *
     * @param position the topic's last position
     */
    default void positionRead(PositionEvent position) {
    }
}
