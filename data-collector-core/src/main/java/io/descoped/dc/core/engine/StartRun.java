package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.Function;

/**
 * The run of the start function of a specification when it is not api's own: the crawl, the journey or the
 * connector's walk of the specification, which each feature runs in its own code. {@link Functions} calls it and holds no class of a feature.
 */
public interface StartRun {

    /**
     * Whether this is the run of a function.
     *
     * @param function the function
     * @return {@code true} when it is this run's
     */
    boolean isOf(Function function);

    /**
     * Runs the start.
     *
     * @param sender what sends the requests of a login through the run
     * @return the page the run ends on, which the steps of the function read as its response, or {@code null} when
     *         the run reads no page: a crawl and a walk send their own requests and have no steps
     * @throws InterruptedException when the thread is interrupted while the run waits
     */
    Fetched run(RequestSender sender) throws InterruptedException;
}
