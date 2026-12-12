package io.descoped.dc.core.executor;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.HostEvent;
import io.descoped.dc.api.observer.LimitWindow;
import io.descoped.dc.api.observer.FunctionEvent;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.core.engine.EngineEvents;
import io.descoped.dc.core.observer.EngineObservers;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * The events of the engine, told to the engine observers as one worker's: each event carries
 * the worker's id, a function its kind and id, and a request its location only. The worker tells the start and the end
 * of the run itself, and the HTTP client and the content store tell what they do by themselves.
 */
final class EngineObserverEvents implements EngineEvents {

    private static final String FEED = "Feed";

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

    private FunctionEvent feed(String feed) {
        return new FunctionEvent(workerId, FEED, feed);
    }

    private PositionEvent position(String topic, String position) {
        return new PositionEvent(workerId, topic, position);
    }

    @Override
    public void feedStarted(String feed, int readAhead) {
        observers.feedStarted(feed(feed), readAhead);
    }

    @Override
    public void pageStarted(String feed) {
        observers.pageStarted(feed(feed));
    }

    @Override
    public void pageStepsDone(String feed) {
        observers.pageCompleted(feed(feed));
    }

    @Override
    public void pageComplete(String feed) {
        observers.pageEntriesCompleted(feed(feed));
    }

    @Override
    public void positionsExpected(String feed, int count) {
        observers.positionsExpected(feed(feed), count);
    }

    @Override
    public void positionsCompleted(String feed, int count) {
        observers.positionsCompleted(feed(feed), count);
    }

    @Override
    public void itemStarted(String kind, String function) {
        observers.entryFannedOut(new FunctionEvent(workerId, kind, function));
    }

    @Override
    public void attemptFailed(String kind, String function, int attempt) {
        observers.attemptFailed(new FunctionEvent(workerId, kind, function), attempt);
    }

    @Override
    public void requestRetried(String url, int attempt) {
        observers.requestRetried(EngineObservers.requestEvent(url), attempt);
    }

    @Override
    public void requestDone(String kind, String function, Duration duration) {
        observers.requestCompleted(new FunctionEvent(workerId, kind, function), duration);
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
    public void limitChanged(String host, int from, int to, String why) {
        observers.limitChanged(new HostEvent(workerId, host), from, to, why);
    }

    @Override
    public void limitWindowEnded(String host, LimitWindow window) {
        observers.limitWindowEnded(new HostEvent(workerId, host), window);
    }

    @Override
    public void hostPaused(String host, Duration wait, String why) {
        observers.hostPaused(new HostEvent(workerId, host), Instant.now().plus(wait), why);
    }

    @Override
    public void hostBlocked(String host, String why, boolean last) {
        observers.hostBlocked(new HostEvent(workerId, host), why, last);
    }

    @Override
    public void hostBudgetWaited(String host, Duration wait, String what) {
        observers.hostBudgetWaited(new HostEvent(workerId, host), wait, what);
    }

    @Override
    public void hostBudgetEnded(String host, String what) {
        observers.hostBudgetEnded(new HostEvent(workerId, host), what);
    }

    @Override
    public void retryRefused(String host) {
        observers.retryRefused(new HostEvent(workerId, host));
    }
}
