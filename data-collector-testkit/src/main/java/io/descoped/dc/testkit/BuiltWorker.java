package io.descoped.dc.testkit;

import java.util.UUID;

/**
 * A worker a case built and has not run, as {@link SpecificationCase#build(String)} gives it: what a test can see of it
 * before {@link SpecificationCase#start(BuiltWorker)} runs it. The worker itself is dc's engine's, which a test does not
 * name.
 */
public final class BuiltWorker {

    private final Object worker;
    private final UUID id;
    private final String topic;

    BuiltWorker(Object worker, UUID id, String topic) {
        this.worker = worker;
        this.id = id;
        this.topic = topic;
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

    // dc's worker, which the case runs
    Object worker() {
        return worker;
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
