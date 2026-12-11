package io.descoped.dc.testkit;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * A worker a case built and has not run, as {@link SpecificationCase#build(String)} gives it: what a test can see of it
 * before {@link SpecificationCase#start(BuiltWorker)} runs it. The worker itself is dc's engine's, which the kit never
 * gives out: it holds only what runs it, stops it and tells how it ended.
 */
public final class BuiltWorker {

    private final UUID id;
    private final String topic;
    private final Runnable run;
    private final Runnable stop;
    private final Supplier<RunStatus> status;

    BuiltWorker(UUID id, String topic, Runnable run, Runnable stop, Supplier<RunStatus> status) {
        this.id = Objects.requireNonNull(id, "id");
        this.topic = topic;
        this.run = Objects.requireNonNull(run, "run");
        this.stop = Objects.requireNonNull(stop, "stop");
        this.status = Objects.requireNonNull(status, "status");
    }

    /**
     * The worker's id, by which an engine observer hears its events.
     *
     * @return the id
     */
    public UUID id() {
        return id;
    }

    /**
     * The topic the worker writes to: the text's, or the one the case gave it.
     *
     * @return the topic
     */
    public String topic() {
        return topic;
    }

    // runs the worker on the calling thread, until it ends
    void run() {
        run.run();
    }

    // asks the worker to stop, as the server stops a task
    void stop() {
        stop.run();
    }

    // the status the worker's observers heard, or null before it ended
    RunStatus status() {
        return status.get();
    }

    /**
     * The worker's id and topic.
     *
     * @return the text
     */
    @Override
    public String toString() {
        return "BuiltWorker[" + id + " " + topic + "]";
    }
}
