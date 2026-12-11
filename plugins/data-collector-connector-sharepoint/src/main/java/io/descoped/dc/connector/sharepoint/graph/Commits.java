package io.descoped.dc.connector.sharepoint.graph;

import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.WalkContext;

/**
 * The changes of parts a step of the walk makes, committed in steps of at most {@value #MOST} parts, so that a site of
 * any number of drives and lists never makes a commit larger than dc allows. Each commit holds the records written
 * since the one before; a run stopped between two finds what the first committed and goes on with the rest.
 */
public final class Commits {

    /**
     * The most parts one commit changes.
     */
    public static final int MOST = 64;

    private final WalkContext context;
    private PartChanges changes = PartChanges.none();
    private int count;

    /**
     * Commits of a walk.
     *
     * @param context the walk's context
     */
    public Commits(WalkContext context) {
        this.context = context;
    }

    /**
     * Puts a part with its state, and commits when {@value #MOST} parts are changed.
     *
     * @param part  the part's key
     * @param state its state
     */
    public void put(String part, String state) {
        changes = changes.put(part, state);
        added();
    }

    /**
     * Removes a part, and commits when {@value #MOST} parts are changed.
     *
     * @param part the part's key
     */
    public void remove(String part) {
        changes = changes.remove(part);
        added();
    }

    /**
     * Commits what is not committed: also a batch whose records change no part.
     */
    public void flush() {
        context.commit(changes);
        changes = PartChanges.none();
        count = 0;
    }

    private void added() {
        if (++count >= MOST) {
            flush();
        }
    }
}
