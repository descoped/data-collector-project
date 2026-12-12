package io.descoped.dc.core;

import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.FunctionEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/*
 * An engine observer that writes down every event that carries a worker's id, of every worker, and every write of the
 * content store, which carries its topic, in the order it hears them, each as the call that tells it to another
 * observer, so that the events can be told again. A write that gives an observation is written down when it is closed,
 * failed or not. An observer told them again keeps the events of its own worker, as a worker's health monitor does.
 */
final class WorkerEventsRecorder implements EngineObserver {

    // one recorded event: its name, and the call that tells it again
    record Recorded(String name, Consumer<EngineObserver> call) {
    }

    private final List<Recorded> recorded = new ArrayList<>();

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

    private void keep(UUID id, String name, Consumer<EngineObserver> call) {
        if (id == null) {
            return;
        }
        keep(name, call);
    }

    private void keep(String name, Consumer<EngineObserver> call) {
        synchronized (recorded) {
            recorded.add(new Recorded(name, call));
        }
    }

    // an observation that writes down, when it is closed, the call that opens, fails and closes one again
    private Observation kept(String name, Function<EngineObserver, Observation> open) {
        return new Observation() {
            private volatile Throwable failure;

            @Override
            public void failed(Throwable failed) {
                failure = failed;
            }

            @Override
            public void close() {
                Throwable failed = failure;
                keep(name, observer -> {
                    Observation observation = open.apply(observer);
                    if (failed != null) {
                        observation.failed(failed);
                    }
                    observation.close();
                });
            }
        };
    }

    @Override
    public Observation addingPage(ContentEvent content) {
        return kept("addingPage", observer -> observer.addingPage(content));
    }

    @Override
    public void entryBuffered(ContentEvent content) {
        keep("entryBuffered", observer -> observer.entryBuffered(content));
    }

    @Override
    public void documentBuffered(ContentEvent content) {
        keep("documentBuffered", observer -> observer.documentBuffered(content));
    }

    @Override
    public Observation publishing(ContentEvent content, int positions) {
        return kept("publishing", observer -> observer.publishing(content, positions));
    }

    @Override
    public void runStarted(RunEvent run) {
        keep(run.worker().workerId(), "runStarted", observer -> observer.runStarted(run));
    }

    @Override
    public void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
        keep(worker.workerId(), "runEnded", observer -> observer.runEnded(worker, status, ended, failure));
    }

    @Override
    public void attemptFailed(FunctionEvent operation, int attempt) {
        keep(operation.workerId(), "attemptFailed", observer -> observer.attemptFailed(operation, attempt));
    }

    @Override
    public void requestCompleted(FunctionEvent operation, Duration duration) {
        keep(operation.workerId(), "requestCompleted", observer -> observer.requestCompleted(operation, duration));
    }

    @Override
    public void feedStarted(FunctionEvent feed, int readAhead) {
        keep(feed.workerId(), "feedStarted", observer -> observer.feedStarted(feed, readAhead));
    }

    @Override
    public void pageStarted(FunctionEvent feed) {
        keep(feed.workerId(), "pageStarted", observer -> observer.pageStarted(feed));
    }

    @Override
    public void pageEntriesCompleted(FunctionEvent feed) {
        keep(feed.workerId(), "pageEntriesCompleted", observer -> observer.pageEntriesCompleted(feed));
    }

    @Override
    public void positionsExpected(FunctionEvent feed, int count) {
        keep(feed.workerId(), "positionsExpected", observer -> observer.positionsExpected(feed, count));
    }

    @Override
    public void positionsCompleted(FunctionEvent feed, int count) {
        keep(feed.workerId(), "positionsCompleted", observer -> observer.positionsCompleted(feed, count));
    }

    @Override
    public void positionsReleased(PositionEvent first, PositionEvent last) {
        keep(first.workerId(), "positionsReleased", observer -> observer.positionsReleased(first, last));
    }
}
