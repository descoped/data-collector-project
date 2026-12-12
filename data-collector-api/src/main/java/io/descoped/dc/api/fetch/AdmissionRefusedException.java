package io.descoped.dc.api.fetch;

import java.util.Objects;

/**
 * dc's host limiter refused a request a fetcher makes of its own ({@link FetcherContext#admit}): the fetcher does not
 * send it, and fails it where it was asked for (a browser fails the page's request), while the fetch goes on. Its
 * message names the host and why, never a URL's path or query.
 */
public class AdmissionRefusedException extends Exception {

    @java.io.Serial
    private static final long serialVersionUID = 1L;

    /**
     * Why a request was refused.
     */
    public enum Reason {
        /**
         * The host blocked dc, or the run met its last block of the host.
         */
        BLOCKED,
        /**
         * A budget of the host is spent: its units would not come free within
         * {@code data.collector.limits.budget-wait}.
         */
        BUDGET_SPENT,
        /**
         * The request would not start within the time it was given.
         */
        LATE
    }

    /**
     * Why the request was refused.
     */
    private final Reason reason;

    /**
     * Creates the refusal.
     *
     * @param reason  why
     * @param message what happened, naming no URL's path or query
     * @throws NullPointerException when the reason is {@code null}
     */
    public AdmissionRefusedException(Reason reason, String message) {
        super(message);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    /**
     * Why the request was refused.
     *
     * @return the reason
     */
    public Reason reason() {
        return reason;
    }
}
