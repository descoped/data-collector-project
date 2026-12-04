package io.descoped.dc.samples.engine;

import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.api.observer.RequestObservation;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * An engine observer that writes down the events it hears while a test has started it, as lines: the event, and the
 * fields that tell it apart (a node's type and id, a request's location, a topic, a position, a count), never a time,
 * a duration or an id that differs between runs. Each line goes to the list of the thread that heard it: the thread
 * that runs the worker, or another (the worker's pool). The end of a request, which the HTTP client's own threads
 * report, goes to a list of its own. Registered in this module's test resources, on the class path, as a deployment
 * registers its
 * own: core's tests are patched into its named module, where the service loader does not read
 * {@code META-INF/services}.
 */
public final class RecordingEngineObserver implements EngineObserver {

    private static final Object LOCK = new Object();
    private static Thread runThread;
    private static final List<String> RUN = new ArrayList<>();
    private static final List<String> OTHER = new ArrayList<>();
    private static final List<String> RESPONSES = new ArrayList<>();

    /**
     * Creates the observer; the service loader calls it.
     */
    public RecordingEngineObserver() {
        // the recording is static: there is one observer per JVM
    }

    /**
     * Starts writing down, from the thread that will run the worker, and forgets what was written before.
     */
    static void start() {
        synchronized (LOCK) {
            runThread = Thread.currentThread();
            RUN.clear();
            OTHER.clear();
            RESPONSES.clear();
        }
    }

    /**
     * Stops writing down.
     */
    static void stop() {
        synchronized (LOCK) {
            runThread = null;
        }
    }

    static List<String> run() {
        synchronized (LOCK) {
            return List.copyOf(RUN);
        }
    }

    static List<String> other() {
        synchronized (LOCK) {
            return List.copyOf(OTHER);
        }
    }

    static List<String> responses() {
        synchronized (LOCK) {
            return List.copyOf(RESPONSES);
        }
    }

    static void note(String line) {
        synchronized (LOCK) {
            if (runThread == null) {
                return;
            }
            Thread thread = Thread.currentThread();
            if (thread == runThread) {
                RUN.add(line);
            } else {
                // a line from a thread of the HTTP client is marked, so that an engine that moves work there shows
                // as that, not as a new order
                OTHER.add(thread.getName().startsWith("HttpClient-") ? "[client] " + line : line);
            }
        }
    }

    static String node(NodeEvent node) {
        return node.type() + (node.id() == null ? "" : " " + node.id());
    }

    @Override
    public void workerStarted(WorkerEvent worker) {
        note("workerStarted " + worker.specificationId() + " " + worker.name());
    }

    @Override
    public void workerFinished(WorkerEvent worker, String status) {
        note("workerFinished " + worker.specificationId() + " " + status);
    }

    @Override
    public Observation nodeStarted(NodeEvent node) {
        note("node " + node(node));
        return new Observation() {
            @Override
            public void failed(Throwable failure) {
                note("node failed " + node(node) + ": " + failure.getClass().getSimpleName());
            }
        };
    }

    @Override
    public RequestObservation requestStarted(RequestEvent request) {
        note("request " + request.location());
        return new RequestObservation() {
            @Override
            public void responded(int statusCode, boolean emptyResponse) {
                synchronized (LOCK) {
                    if (runThread != null) {
                        RESPONSES.add("responded " + statusCode + (emptyResponse ? " empty" : ""));
                    }
                }
            }
        };
    }

    @Override
    public void requestRetried(RequestEvent request, int attempt) {
        note("requestRetried " + request.location() + " " + attempt);
    }

    @Override
    public void runStarted(RunEvent run) {
        note("runStarted " + node(run.start()) + " " + run.topic());
    }

    @Override
    public void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
        note("runEnded " + status + (failure == null ? "" : ": " + failure.getClass().getSimpleName()));
    }

    @Override
    public void attemptFailed(NodeEvent operation, int attempt) {
        note("attemptFailed " + node(operation) + " " + attempt);
    }

    @Override
    public void requestCompleted(NodeEvent operation, Duration duration) {
        note("requestCompleted " + node(operation));
    }

    @Override
    public void paginateStarted(NodeEvent paginate, int prefetchThreshold) {
        note("paginateStarted " + node(paginate) + " " + prefetchThreshold);
    }

    @Override
    public void pageStarted(NodeEvent paginate) {
        note("pageStarted " + node(paginate));
    }

    @Override
    public void pageEntriesCompleted(NodeEvent paginate) {
        note("pageEntriesCompleted " + node(paginate));
    }

    @Override
    public void positionsExpected(NodeEvent paginate, int count) {
        note("positionsExpected " + node(paginate) + " " + count);
    }

    @Override
    public void positionsCompleted(NodeEvent paginate, int count) {
        note("positionsCompleted " + node(paginate) + " " + count);
    }

    @Override
    public void positionsReleased(PositionEvent first, PositionEvent last) {
        note("positionsReleased " + first.topic() + " " + first.position() + " " + last.position());
    }

    @Override
    public void positionRead(PositionEvent position) {
        note("positionRead " + position.topic() + " " + position.position());
    }

    @Override
    public void operationFailed(RequestEvent request, Throwable failure) {
        note("operationFailed " + request.location() + ": " + failure.getClass().getSimpleName());
    }

    @Override
    public void pageCompleted(NodeEvent paginate) {
        note("pageCompleted " + node(paginate));
    }

    @Override
    public void entryFannedOut(NodeEvent parallel) {
        note("entryFannedOut " + node(parallel));
    }

    @Override
    public Observation addingPage(ContentEvent content) {
        note("addingPage " + content.topic());
        return Observation.NONE;
    }

    @Override
    public void entryBuffered(ContentEvent content) {
        note("entryBuffered " + content.topic());
    }

    @Override
    public void documentBuffered(ContentEvent content) {
        note("documentBuffered " + content.topic());
    }

    @Override
    public Observation publishing(ContentEvent content, int positions) {
        note("publishing " + content.topic() + " " + positions);
        return Observation.NONE;
    }
}
