package io.descoped.dc.api.connector;

import java.util.List;
import java.util.Optional;

/**
 * The state of a walk ({@link WalkContext#state}): the pass it walks, whether an earlier run began that pass, and each
 * part as the last commit left it. A part keeps its state from one pass to the next, until a commit removes it: a
 * new pass starts from what the pass before ended with, such as the link a source gives for the changes after it.
 * dc implements it; it reads the commits made so far, this run's too.
 */
public interface WalkState {

    /**
     * The number of the pass the run walks, from 1.
     *
     * @return the number
     */
    long pass();

    /**
     * Whether an earlier run began the pass and stopped before it ended, so this run goes on with it.
     *
     * @return whether the pass is resumed
     */
    boolean resumed();

    /**
     * The state of a part, as the last commit that put it left it.
     *
     * @param part the part's key
     * @return its state, JSON, or empty when the walk has no such part
     */
    Optional<String> part(String part);

    /**
     * The keys of every part, sorted.
     *
     * @return the keys
     */
    List<String> parts();
}
