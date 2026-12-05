package io.descoped.dc.core.executor;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.observer.EngineObservers;

import java.time.Duration;
import java.util.UUID;

/**
 * The events of the engine that runs the model, told to the engine observers as one worker's: each event carries
 * the worker's id, a function its kind and id, and a request its location only. The worker tells the start and the end
 * of the run itself, and the HTTP client and the content store tell what they do by themselves.
 */
final class EngineObserverEvents implements EngineEvents {

    private static final String PAGINATE = "Paginate";

    private final UUID workerId;
    private final EngineObserver observers;

    /**
     * The events of a worker, told to the observers of the JVM.
     *
     * @param workerId the worker's id
     */
    EngineObserverEvents(UUID workerId) {
        this.workerId = workerId;
        this.observers = EngineObservers.instance();
    }

    private NodeEvent paginate(String paginate) {
        return new NodeEvent(workerId, PAGINATE, paginate);
    }

    private PositionEvent position(String topic, String position) {
        return new PositionEvent(workerId, topic, position);
    }

    @Override
    public void paginateStarted(String paginate, int readAhead) {
        observers.paginateStarted(paginate(paginate), readAhead);
    }

    @Override
    public void pageStarted(String paginate) {
        observers.pageStarted(paginate(paginate));
    }

    @Override
    public void pageStepsDone(String paginate) {
        observers.pageCompleted(paginate(paginate));
    }

    @Override
    public void pageComplete(String paginate) {
        observers.pageEntriesCompleted(paginate(paginate));
    }

    @Override
    public void positionsExpected(String paginate, int count) {
        observers.positionsExpected(paginate(paginate), count);
    }

    @Override
    public void positionsCompleted(String paginate, int count) {
        observers.positionsCompleted(paginate(paginate), count);
    }

    @Override
    public void itemStarted(String kind, String function) {
        observers.entryFannedOut(new NodeEvent(workerId, kind, function));
    }

    @Override
    public void attemptFailed(String kind, String function, int attempt) {
        observers.attemptFailed(new NodeEvent(workerId, kind, function), attempt);
    }

    @Override
    public void requestRetried(String url, int attempt) {
        observers.requestRetried(EngineObservers.requestEvent(url), attempt);
    }

    @Override
    public void requestDone(String kind, String function, Duration duration) {
        observers.requestCompleted(new NodeEvent(workerId, kind, function), duration);
    }

    @Override
    public void getFailed(String url, Throwable failure) {
        observers.operationFailed(EngineObservers.requestEvent(url), failure);
    }

    @Override
    public void positionsReleased(String topic, String first, String last) {
        observers.positionsReleased(position(topic, first), position(topic, last));
    }

    @Override
    public void positionRead(String topic, String position) {
        observers.positionRead(position(topic, position));
    }
}
