package io.descoped.dc.core.executor;

import io.descoped.dc.api.content.ContentStore;
import io.descoped.dc.api.context.ExecutionContext;
import io.descoped.dc.api.http.Client;
import io.descoped.dc.api.observer.WorkerEvent;

/**
 * What a worker's run needs of the engine it runs on: the worker does everything around the run itself (it tells its
 * observers, opens its topics, reads what is committed, discards what a failed run buffered, closes its client, its
 * topics and a store it made), and asks the engine for the rest. {@link NodeEngineRun} is today's engine, which runs
 * nodes; {@link ModelEngineRun} is the engine that runs the model.
 */
interface EngineRun {

    /**
     * The topic of the run: the worker's, or else the specification's.
     *
     * @return the topic
     */
    String topic();

    /**
     * The content store the run writes to.
     *
     * @return the store, or {@code null} when there is none
     */
    ContentStore contentStore();

    /**
     * The HTTP client of the run, which the worker closes when the run ends.
     *
     * @return the client, or {@code null} when there is none
     */
    Client client();

    /**
     * What an earlier run of the topic committed, which the worker reads before the run.
     *
     * @return the positions, or {@code null} when the run keeps none
     */
    CommittedPositions committed();

    /**
     * Whether a paginate the run reaches keeps its pages, so that the worker opens the page topic too.
     *
     * @return {@code true} when one does
     */
    boolean keepsPages();

    /**
     * Tells the engine observers that the run starts, and what it is set up with.
     *
     * @param worker the worker
     */
    void runStarted(WorkerEvent worker);

    /**
     * Runs the specification on the calling thread, and returns when the run has ended.
     *
     * @return what {@link Worker#run()} returns
     */
    ExecutionContext execute();

    /**
     * Ends what the engine keeps running after the run, such as a thread pool: the worker calls it once for each run,
     * after the run when it ends well, or else after the engine observers heard how it ended.
     */
    void shutDown();

    /**
     * Asks the run to stop.
     */
    void stop();

    /**
     * Removes the entry limit given to the worker and starts its count again, for the next run.
     */
    void resetLimit();
}
