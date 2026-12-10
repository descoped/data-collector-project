package io.descoped.dc.api.connector;

/**
 * One run of a connector: it walks its source from where the state of its walk says, through dc
 * ({@link WalkContext}), and returns when the pass it walks has ended. dc then writes the end of the pass, and the next
 * run starts a new pass with the state the walk left.
 * <p>
 * The walk decides only what to ask next and what to keep: dc sends every request, with the login, the limits of the
 * host, the guard against addresses dc must not reach and the redirects; dc writes the stream and its page topic; the
 * walk never sees a token, a secret, the HTTP client or the content store.
 */
@FunctionalInterface
public interface Walk {

    /**
     * Walks until the pass ends, and returns normally only then. A run that is stopped, a request that fails, or a
     * rule of dc the walk broke, ends the walk with what was thrown, which the walk lets pass; the next run goes on
     * from the last commit.
     *
     * @param context what the walk asks dc for
     * @throws InterruptedException when the thread is interrupted while it waits: the run was stopped
     * @throws WalkFailedException  when the walk meets what it cannot go on from, with a reason dc logs
     */
    void run(WalkContext context) throws InterruptedException;
}
