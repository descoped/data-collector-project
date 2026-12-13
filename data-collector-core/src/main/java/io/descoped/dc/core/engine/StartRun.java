package io.descoped.dc.core.engine;

import io.descoped.dc.api.model.Function;
import io.descoped.dc.api.model.api.Restart;

import java.util.Map;

/**
 * The run of the start function of a specification when it is not api's own: the crawl, the journey or the
 * connector's walk of the specification, which each feature runs in its own code. {@code Functions}, in {@code api},
 * calls it and holds no class of a feature.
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

    /**
     * The values the run read, once it has run, which the steps of the function on its page see beside the
     * specification's parameters: the {@code next} values of a journey by requests.
     *
     * @return the values, by name; none by default
     */
    default Map<String, Object> values() {
        return Map.of();
    }

    /**
     * Tells the run that the steps of its function on its page are done, and every listing they reached has written
     * what ends it: a journey by requests then ends its pass. Nothing by default.
     */
    default void ended() {
        // a run ends nothing of its own after its steps by default
    }

    /**
     * The statuses with which the source may refuse the first request the steps of the function send in this run,
     * which start the run over ({@link #restart}): of a journey by requests that goes on after its hand-over, its
     * {@code restart when status} line.
     *
     * @return the statuses, or {@code null} for none; none by default
     */
    default Restart afterHandOver() {
        return null;
    }

    /**
     * Starts the run over, once the source refused the first request of its steps with a status of
     * {@link #afterHandOver}.
     *
     * @param sender what sends the requests
     * @param status the status the source refused with
     * @return the page the run ends on, which the steps read again
     * @throws InterruptedException when the thread is interrupted while the run waits
     */
    default Fetched restart(RequestSender sender, int status) throws InterruptedException {
        throw new IllegalStateException("This run does not start over: it has no statuses after its hand-over");
    }
}
