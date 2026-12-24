package io.descoped.dc.core.executor;

import java.io.Serial;

/**
 * A probe refuses to fetch for a function: the specification has no such function, the function is a crawl, a journey
 * or a connector, or an argument is missing or not one the function takes. The message says which, by the ids of the
 * specification; it never shows a value.
 */
public class ProbeRefusedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what the probe cannot do, and why
     */
    public ProbeRefusedException(String message) {
        super(message);
    }
}
