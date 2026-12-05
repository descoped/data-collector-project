package io.descoped.dc.core.executor;

import java.io.Serial;

/**
 * A dry run refuses to try a function: the function is not a request function of the specification, or its page
 * needs what a dry run does not have (a processor, a signed grant, a second answer). The message says which, by the
 * ids of the specification and the status of the saved response; it never shows a value.
 */
public class DryRunRefusedException extends RuntimeException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what the dry run cannot do, and why
     */
    public DryRunRefusedException(String message) {
        super(message);
    }
}
