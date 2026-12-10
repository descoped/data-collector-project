package io.descoped.dc.api.connector;

/**
 * The failure of a walk that meets what it cannot go on from: an answer it does not know, a page without a link. Its
 * reason is the connector's own text, which dc logs as it is, so it names what went wrong and never a value: no URL
 * with its query, no part of a document, no value of the text. The run fails; the next run goes on from the last
 * commit.
 */
public class WalkFailedException extends RuntimeException {

    @java.io.Serial
    private static final long serialVersionUID = 1L;

    /**
     * A failure with a reason.
     *
     * @param reason what went wrong, as dc may log it
     */
    public WalkFailedException(String reason) {
        super(reason);
    }

    /**
     * A failure with a reason and its cause, which dc logs by its class only.
     *
     * @param reason what went wrong, as dc may log it
     * @param cause  the cause
     */
    public WalkFailedException(String reason, Throwable cause) {
        super(reason, cause);
    }

    /**
     * What went wrong, as the connector wrote it.
     *
     * @return the reason
     */
    public String reason() {
        return getMessage();
    }
}
