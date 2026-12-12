package io.descoped.dc.api.error;

/**
 * Thrown when the run of a specification fails.
 */
public class RunFailedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     */
    public RunFailedException() {
    }

    /**
     * Creates the exception with a message.
     *
     * @param message the message
     */
    public RunFailedException(String message) {
        super(message);
    }

    /**
     * Creates the exception with a message and a cause.
     *
     * @param message the message
     * @param cause   the cause
     */
    public RunFailedException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * Creates the exception with a cause.
     *
     * @param cause the cause
     */
    public RunFailedException(Throwable cause) {
        super(cause);
    }

    /**
     * Creates the exception with the options of {@link RuntimeException}.
     *
     * @param message            the message
     * @param cause              the cause
     * @param enableSuppression  whether suppression is enabled
     * @param writableStackTrace whether the stack trace is writable
     */
    public RunFailedException(String message, Throwable cause, boolean enableSuppression, boolean writableStackTrace) {
        super(message, cause, enableSuppression, writableStackTrace);
    }
}
