package io.descoped.dc.core.api;

/**
 * The answer to the first request of a feed's pass that starts from what an earlier pass left, refused with a status
 * of its {@code restart when status} line: the feed starts a new pass over ({@link FeedLoop}). It is no failure, and
 * it carries no message of the source.
 */
public final class Restarted extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;

    Restarted(int status) {
        super("restart when status " + status, null, false, false);
        this.status = status;
    }

    /**
     * The status the source refused with.
     *
     * @return the status
     */
    int status() {
        return status;
    }
}
