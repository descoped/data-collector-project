package io.descoped.dc.core.executor;

import java.io.Serial;

/**
 * The parameters of a specification do not give a worker what it needs: the default of a parameter cannot be
 * evaluated, or the topic, filled in with the values of the parameters, is null somewhere or is not a topic name. It is
 * a fault of the specification or of the values a task gives, which a server answers {@code 400}; a fault of the
 * configuration is not one. The message names the parameter or the field and shows no value.
 */
public class ParameterException extends IllegalArgumentException {

    @Serial
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception.
     *
     * @param message what cannot be had, by the name of the parameter or the field
     * @param cause   the failure of the evaluation, or {@code null}
     */
    public ParameterException(String message, Throwable cause) {
        super(message, cause);
    }
}
