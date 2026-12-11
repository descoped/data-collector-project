package io.descoped.dc.connector.sharepoint.graph;

import io.descoped.dc.api.connector.PartChanges;
import io.descoped.dc.api.connector.WalkContext;

import java.nio.charset.StandardCharsets;

/**
 * The changes of parts a step of the walk makes, committed in steps of at most {@value #MOST} parts and of at most
 * {@value #MOST_BYTES} bytes (the length of each key and each state, as dc counts them; dc allows 1 MiB of changes in
 * a commit), so that a site of any number of drives and lists never makes a commit larger than dc allows. Each commit
 * holds the records written since the one before; a run stopped between two finds what the first committed and goes on
 * with the rest.
 */
public final class Commits {

    /**
     * The most parts one commit changes.
     */
    public static final int MOST = 64;

    /**
     * The most bytes one commit changes: under what dc allows, 1 MiB.
     */
    public static final int MOST_BYTES = 960 * 1024;

    private final WalkContext context;
    private PartChanges changes = PartChanges.none();
    private int count;
    private int bytes;

    /**
     * Commits of a walk.
     *
     * @param context the walk's context
     */
    public Commits(WalkContext context) {
        this.context = context;
    }

    /**
     * Puts a part with its state: the commit before is made first when this part would pass {@value #MOST_BYTES}
     * bytes, and one is made when {@value #MOST} parts are changed.
     *
     * @param part  the part's key
     * @param state its state
     */
    public void put(String part, String state) {
        make(part.length() + state.getBytes(StandardCharsets.UTF_8).length);
        changes = changes.put(part, state);
        added();
    }

    /**
     * Removes a part: the commit before is made first when this part would pass {@value #MOST_BYTES} bytes, and one
     * is made when {@value #MOST} parts are changed.
     *
     * @param part the part's key
     */
    public void remove(String part) {
        make(part.length());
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
        bytes = 0;
    }

    // room for a change of this many bytes: the commit so far is made when it would pass the most
    private void make(int size) {
        if (count > 0 && bytes + size > MOST_BYTES) {
            flush();
        }
        bytes += size;
    }

    private void added() {
        if (++count >= MOST) {
            flush();
        }
    }
}
