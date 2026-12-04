package io.descoped.dc.core;

import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/*
 * An engine observer that writes down the events of one worker that carry its id, in the order it hears them, each as
 * the call that tells it to another observer, so that the events can be told again. The worker's id is set when the
 * worker starts, before its run starts; an event of another worker, or one heard before, is not written down.
 */
final class WorkerEventsRecorder implements EngineObserver {

    // one recorded event: its name, and the call that tells it again
    record Recorded(String name, Consumer<EngineObserver> call) {
    }

    private final List<Recorded> recorded = new ArrayList<>();
    private volatile UUID workerId;

    void workerId(UUID id) {
        this.workerId = id;
    }

    // the recorded events, in the order they were heard
    List<Recorded> events() {
        synchronized (recorded) {
            return List.copyOf(recorded);
        }
    }

    // tells the recorded events, in their order, to an observer
    void replay(EngineObserver observer) {
        events().forEach(event -> event.call().accept(observer));
    }

    private void record(UUID id, String name, Consumer<EngineObserver> call) {
        if (id == null || !id.equals(workerId)) {
            return;
        }
        synchronized (recorded) {
            recorded.add(new Recorded(name, call));
        }
    }

    @Override
    public void runStarted(RunEvent run) {
        record(run.worker().workerId(), "runStarted", observer -> observer.runStarted(run));
    }

    @Override
    public void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
        record(worker.workerId(), "runEnded", observer -> observer.runEnded(worker, status, ended, failure));
    }

    @Override
    public void attemptFailed(NodeEvent operation, int attempt) {
        record(operation.workerId(), "attemptFailed", observer -> observer.attemptFailed(operation, attempt));
    }

    @Override
    public void requestCompleted(NodeEvent operation, Duration duration) {
        record(operation.workerId(), "requestCompleted", observer -> observer.requestCompleted(operation, duration));
    }

    @Override
    public void paginateStarted(NodeEvent paginate, int prefetchThreshold) {
        record(paginate.workerId(), "paginateStarted", observer -> observer.paginateStarted(paginate, prefetchThreshold));
    }

    @Override
    public void pageStarted(NodeEvent paginate) {
        record(paginate.workerId(), "pageStarted", observer -> observer.pageStarted(paginate));
    }

    @Override
    public void pageEntriesCompleted(NodeEvent paginate) {
        record(paginate.workerId(), "pageEntriesCompleted", observer -> observer.pageEntriesCompleted(paginate));
    }

    @Override
    public void positionsExpected(NodeEvent paginate, int count) {
        record(paginate.workerId(), "positionsExpected", observer -> observer.positionsExpected(paginate, count));
    }

    @Override
    public void positionsCompleted(NodeEvent paginate, int count) {
        record(paginate.workerId(), "positionsCompleted", observer -> observer.positionsCompleted(paginate, count));
    }

    @Override
    public void positionsReleased(PositionEvent first, PositionEvent last) {
        record(first.workerId(), "positionsReleased", observer -> observer.positionsReleased(first, last));
    }

    @Override
    public void positionRead(PositionEvent position) {
        record(position.workerId(), "positionRead", observer -> observer.positionRead(position));
    }
}
