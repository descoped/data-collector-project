package io.descoped.dc.core.executor;

import io.descoped.dc.api.ConfigurationMap;
import io.descoped.dc.api.Termination;
import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.http.Headers;
import io.descoped.dc.api.node.Base;
import io.descoped.dc.api.node.NodeWalker;
import io.descoped.dc.api.node.Paginate;
import io.descoped.dc.api.node.Security;
import io.descoped.dc.api.observer.RunEvent;
import io.descoped.dc.api.observer.WorkerEvent;
import io.descoped.dc.api.plan.Plan;
import io.descoped.dc.api.security.Masking;
import io.descoped.dc.core.handler.ParallelHandler;
import io.descoped.dc.core.observer.EngineObservers;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A run on today's engine: the root step of the plan, the start function, executed with the worker's execution
 * context on the worker's thread pool. Everything the run needs is a service or a state of that context.
 */
final class NodeEngineRun implements EngineRun {

    private static final String HTTP_CLIENT_TIMEOUT_SECONDS = "data.collector.http.client.timeout.seconds";
    private static final String HTTP_REQUEST_TIMEOUT_SECONDS = "data.collector.http.request.timeout.seconds";
    private static final String GLOBAL_TOPIC = "global.topic";

    // the specification's plan, compiled by the builder; the run executes its root step
    private final Plan plan;
    // what the run reads of its specification, also registered in the context's services
    private final SpecificationRun run;
    private final ExecutionContext context;

    /**
     * A run of a plan.
     *
     * @param plan    the plan
     * @param run     what the run reads of its specification
     * @param context the worker's execution context, with the run's services
     */
    NodeEngineRun(Plan plan, SpecificationRun run, ExecutionContext context) {
        this.plan = plan;
        this.run = run;
        this.context = context;
    }

    @Override
    public String topic() {
        return run.topic();
    }

    @Override
    public ContentStore contentStore() {
        return context.services().get(ContentStore.class);
    }

    @Override
    public Client client() {
        return context.services().get(Client.class);
    }

    @Override
    public CommittedPositions committed() {
        return context.services().contains(CommittedPositions.class)
                ? context.services().get(CommittedPositions.class)
                : null;
    }

    @Override
    public boolean keepsPages() {
        AtomicBoolean addsPageContent = new AtomicBoolean();
        NodeWalker.walk(plan.specification(), descendant -> {
            if (descendant instanceof Paginate(_, _, _, _, _, boolean addPageContent, _) && addPageContent) {
                addsPageContent.set(true);
            }
        });
        return addsPageContent.get();
    }

    // the engine observers are told what the run is set up with
    @Override
    public void runStarted(WorkerEvent worker) {
        Base startFunction = plan.root().node();
        FixedThreadPool threadPool = context.services().get(FixedThreadPool.class);
        Security security = run.security();
        ConfigurationMap configurationMap = context.services().get(ConfigurationMap.class);
        Headers requestHeaders = context.state(Headers.class) != null ? context.state(Headers.class) : run.headers();
        RunEvent.Settings settings = new RunEvent.Settings(
                configurationMap == null ? 0 : Integer.parseInt(configurationMap.get(HTTP_CLIENT_TIMEOUT_SECONDS)),
                configurationMap == null ? 0 : Integer.parseInt(configurationMap.get(HTTP_REQUEST_TIMEOUT_SECONDS)),
                requestHeaders == null ? Map.of() : Masking.of(configurationMap).headers(requestHeaders.asMap()),
                security == null ? null : security.sslBundleName(),
                threadPool.corePoolSize(),
                threadPool.maximumPoolSize());
        EngineObservers.instance().runStarted(new RunEvent(worker, Instant.now(),
                EngineObservers.nodeEvent(context, startFunction), context.state(GLOBAL_TOPIC), settings));
    }

    // the specification's variables, evaluated once before the start node runs, are the variables of the run's first
    // context, so every node sees their values; after the producers are opened, so a variable that reads the resume
    // mark reads what is committed. Then the start node, and the tasks it left running, such as parallel entries
    // outside a paginate (#24)
    @Override
    public ExecutionContext execute() {
        context.variables().putAll(run.evaluateVariables(context));
        ExecutionContext output = Executor.execute(plan.root(), context);
        if (context.services().contains(WorkerTasks.class)) {
            context.services().get(WorkerTasks.class).awaitAll();
        }
        return output;
    }

    @Override
    public void shutDown() {
        context.services().get(FixedThreadPool.class).shutdownAndAwaitTermination();
    }

    @Override
    public void stop() {
        context.services().get(Termination.class).terminate();
    }

    @Override
    public void resetLimit() {
        context.state(ParallelHandler.MAX_NUMBER_OF_ITERATIONS, null);
        if (context.services().contains(ParallelHandler.Counters.class)) {
            context.services().get(ParallelHandler.Counters.class).resetNumberOfIterations();
        }
    }
}
