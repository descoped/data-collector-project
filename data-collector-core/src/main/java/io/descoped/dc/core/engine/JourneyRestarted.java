package io.descoped.dc.core.engine;

/**
 * An answer with a status of a journey's {@code restart when status} line: to the first request a journey by requests
 * sends after a request an earlier run did ({@code ApiJourneyRun}, in {@code journey}), or to the first request its
 * steps send in a run that goes on after its hand-over ({@code Functions}, in {@code api}): the restart of a
 * {@link StartRun}. The journey starts over at its first request, in a new pass. It is no failure, and it carries no
 * message of the source. It is not a feed's {@code Restarted}, which a feed takes as its own.
 */
public final class JourneyRestarted extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final int status;

    public JourneyRestarted(int status) {
        super("restart when status " + status, null, false, false);
        this.status = status;
    }

    /**
     * The status the source refused with.
     *
     * @return the status
     */
    public int status() {
        return status;
    }

    /**
     * The restart a failure is, or carries among its causes: a feed or a group of items the steps ran in gives it on,
     * wrapped.
     *
     * @param failure the failure
     * @return the restart, or {@code null} when it is none
     */
    public static JourneyRestarted in(Throwable failure) {
        for (Throwable at = failure; at != null; at = at.getCause()) {
            if (at instanceof JourneyRestarted restarted) {
                return restarted;
            }
        }
        return null;
    }
}
