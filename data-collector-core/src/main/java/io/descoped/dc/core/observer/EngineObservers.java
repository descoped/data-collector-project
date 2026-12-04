package io.descoped.dc.core.observer;

import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.Identity;
import io.descoped.dc.api.node.NodeWithId;
import io.descoped.dc.api.observer.ContentEvent;
import io.descoped.dc.api.observer.EngineObserver;
import io.descoped.dc.api.observer.NodeEvent;
import io.descoped.dc.api.observer.Observation;
import io.descoped.dc.api.observer.PositionEvent;
import io.descoped.dc.api.observer.RequestEvent;
import io.descoped.dc.api.observer.RequestObservation;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.core.http.URLInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * The engine observers found with {@link ServiceLoader}, and those added for a while with {@link #add(EngineObserver)},
 * as one observer. Every call reaches every observer: the found ones in the order of their class names, then the added
 * ones in the order they were added. A {@link RuntimeException} an observer throws is logged once for that observer and
 * event, with its class only, and does not reach the engine; an {@link Error} does.
 */
public final class EngineObservers implements EngineObserver {

    private static final Logger LOG = LoggerFactory.getLogger(EngineObservers.class);

    private static final EngineObservers INSTANCE = new EngineObservers(load());

    private final List<EngineObserver> found;
    // added and removed while workers run on other threads, which read it for every event
    private final List<EngineObserver> added = new CopyOnWriteArrayList<>();
    private final Set<String> warned = ConcurrentHashMap.newKeySet();

    EngineObservers(List<EngineObserver> found) {
        this.found = List.copyOf(found);
    }

    /**
     * The observers of this JVM.
     *
     * @return the observers
     */
    public static EngineObservers instance() {
        return INSTANCE;
    }

    static List<EngineObserver> load() {
        List<EngineObserver> loaded = new ArrayList<>();
        ServiceLoader<EngineObserver> loader = ServiceLoader.load(EngineObserver.class, EngineObservers.class.getClassLoader());
        for (ServiceLoader.Provider<EngineObserver> provider : loader.stream().toList()) {
            try {
                loaded.add(provider.get());
            } catch (ServiceConfigurationError e) {
                LOG.warn("Engine observer {} could not be created: {}", provider.type().getName(), e.getClass().getName());
            }
        }
        loaded.sort(Comparator.comparing(observer -> observer.getClass().getName()));
        LOG.info("Engine observers: {}", loaded.stream().map(observer -> observer.getClass().getName()).toList());
        return loaded;
    }

    /**
     * Adds an observer, which hears every event from now on, of every worker, until it is removed.
     *
     * @param observer the observer
     */
    public void add(EngineObserver observer) {
        added.add(observer);
    }

    /**
     * Removes an observer that was added; it hears no event that starts after this returns.
     *
     * @param observer the observer
     */
    public void remove(EngineObserver observer) {
        added.remove(observer);
    }

    /**
     * The worker a context belongs to: the event the worker registers in the services of its context.
     *
     * @param context the context, or {@code null}
     * @return the worker, or {@code null} for a context that no worker made
     */
    public static WorkerEvent worker(ExecutionContext context) {
        return context == null || context.services() == null ? null : context.services().get(WorkerEvent.class);
    }

    /**
     * The id of the worker a context belongs to.
     *
     * @param context the context, or {@code null}
     * @return the worker's id, or {@code null} for a context that no worker made
     */
    public static UUID workerId(ExecutionContext context) {
        WorkerEvent worker = worker(context);
        return worker == null ? null : worker.workerId();
    }

    /**
     * The event of a node that a worker runs.
     *
     * @param context the context the node runs with, which tells the worker
     * @param node    the node
     * @return the worker's id and the node's type and id
     */
    public static NodeEvent nodeEvent(ExecutionContext context, Base node) {
        String type = node.kind();
        String id = switch (node) {
            case NodeWithId withId -> withId.id();
            case Identity identity -> identity.id();
            default -> null;
        };
        return new NodeEvent(workerId(context), type, id);
    }

    /**
     * The event of a position of a topic that a worker sees.
     *
     * @param context  the context, which tells the worker
     * @param topic    the topic
     * @param position the position, or {@code null}
     * @return the event
     */
    public static PositionEvent positionEvent(ExecutionContext context, String topic, String position) {
        return new PositionEvent(workerId(context), topic, position);
    }

    /**
     * The event of a request.
     *
     * @param url the request's URL, or {@code null}
     * @return its location, empty when the URL is not known or cannot be read
     */
    public static RequestEvent requestEvent(String url) {
        try {
            return new RequestEvent(new URLInfo(url).getLocation().orElse(""));
        } catch (RuntimeException _) {
            return new RequestEvent("");
        }
    }

    @Override
    public void workerStarted(WorkerEvent worker) {
        each("workerStarted", observer -> observer.workerStarted(worker));
    }

    @Override
    public void workerFinished(WorkerEvent worker, String status) {
        each("workerFinished", observer -> observer.workerFinished(worker, status));
    }

    @Override
    public void runStarted(RunEvent run) {
        each("runStarted", observer -> observer.runStarted(run));
    }

    @Override
    public void runEnded(WorkerEvent worker, String status, Instant ended, Throwable failure) {
        each("runEnded", observer -> observer.runEnded(worker, status, ended, failure));
    }

    @Override
    public Observation nodeStarted(NodeEvent node) {
        return start("nodeStarted", observer -> observer.nodeStarted(node));
    }

    @Override
    public RequestObservation requestStarted(RequestEvent request) {
        return start("requestStarted", observer -> observer.requestStarted(request));
    }

    @Override
    public void requestRetried(RequestEvent request, int attempt) {
        each("requestRetried", observer -> observer.requestRetried(request, attempt));
    }

    @Override
    public void attemptFailed(NodeEvent operation, int attempt) {
        each("attemptFailed", observer -> observer.attemptFailed(operation, attempt));
    }

    @Override
    public void requestCompleted(NodeEvent operation, Duration duration) {
        each("requestCompleted", observer -> observer.requestCompleted(operation, duration));
    }

    @Override
    public void operationFailed(RequestEvent request, Throwable failure) {
        each("operationFailed", observer -> observer.operationFailed(request, failure));
    }

    @Override
    public void pageCompleted(NodeEvent paginate) {
        each("pageCompleted", observer -> observer.pageCompleted(paginate));
    }

    @Override
    public void paginateStarted(NodeEvent paginate, int prefetchThreshold) {
        each("paginateStarted", observer -> observer.paginateStarted(paginate, prefetchThreshold));
    }

    @Override
    public void pageStarted(NodeEvent paginate) {
        each("pageStarted", observer -> observer.pageStarted(paginate));
    }

    @Override
    public void pageEntriesCompleted(NodeEvent paginate) {
        each("pageEntriesCompleted", observer -> observer.pageEntriesCompleted(paginate));
    }

    @Override
    public void positionsExpected(NodeEvent paginate, int count) {
        each("positionsExpected", observer -> observer.positionsExpected(paginate, count));
    }

    @Override
    public void positionsCompleted(NodeEvent paginate, int count) {
        each("positionsCompleted", observer -> observer.positionsCompleted(paginate, count));
    }

    @Override
    public void entryFannedOut(NodeEvent parallel) {
        each("entryFannedOut", observer -> observer.entryFannedOut(parallel));
    }

    @Override
    public Observation addingPage(ContentEvent content) {
        return start("addingPage", observer -> observer.addingPage(content));
    }

    @Override
    public void entryBuffered(ContentEvent content) {
        each("entryBuffered", observer -> observer.entryBuffered(content));
    }

    @Override
    public void documentBuffered(ContentEvent content) {
        each("documentBuffered", observer -> observer.documentBuffered(content));
    }

    @Override
    public Observation publishing(ContentEvent content, int positions) {
        return start("publishing", observer -> observer.publishing(content, positions));
    }

    @Override
    public void positionsReleased(PositionEvent first, PositionEvent last) {
        each("positionsReleased", observer -> observer.positionsReleased(first, last));
    }

    @Override
    public void positionRead(PositionEvent position) {
        each("positionRead", observer -> observer.positionRead(position));
    }

    private void each(String event, Consumer<EngineObserver> call) {
        each(found, event, call);
        each(added, event, call);
    }

    private void each(List<EngineObserver> observers, String event, Consumer<EngineObserver> call) {
        for (EngineObserver observer : observers) {
            try {
                call.accept(observer);
            } catch (RuntimeException e) {
                warn(observer, event, e);
            }
        }
    }

    private Observations start(String event, Function<EngineObserver, ? extends Observation> call) {
        List<Started> started = new ArrayList<>();
        start(found, event, call, started);
        start(added, event, call, started);
        return new Observations(started);
    }

    private void start(List<EngineObserver> observers, String event, Function<EngineObserver, ? extends Observation> call, List<Started> started) {
        for (EngineObserver observer : observers) {
            try {
                Observation observation = call.apply(observer);
                if (observation != null && observation != Observation.NONE && observation != RequestObservation.NONE) {
                    started.add(new Started(observer, event, observation));
                }
            } catch (RuntimeException e) {
                warn(observer, event, e);
            }
        }
    }

    void warn(EngineObserver observer, String event, RuntimeException e) {
        String name = observer.getClass().getName();
        if (warned.add(name + "#" + event)) {
            LOG.warn("Engine observer {} failed on {}: {}", name, event, e.getClass().getName());
        }
    }

    private record Started(EngineObserver observer, String event, Observation observation) {
    }

    // the observations of one event, each called safely
    private final class Observations implements RequestObservation {

        private final List<Started> started;

        private Observations(List<Started> started) {
            this.started = started;
        }

        @Override
        public void responded(int statusCode, boolean emptyResponse) {
            each(observation -> {
                if (observation instanceof RequestObservation request) {
                    request.responded(statusCode, emptyResponse);
                }
            });
        }

        @Override
        public void failed(Throwable failure) {
            each(observation -> observation.failed(failure));
        }

        @Override
        public void close() {
            each(Observation::close);
        }

        private void each(Consumer<Observation> call) {
            for (Started one : started) {
                try {
                    call.accept(one.observation());
                } catch (RuntimeException e) {
                    warn(one.observer(), one.event(), e);
                }
            }
        }
    }
}
