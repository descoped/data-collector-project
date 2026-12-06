package io.descoped.dc.api.function;

import java.util.List;

/**
 * A function of a {@link FunctionProvider}: values to a value. The arguments are the values of the call's arguments,
 * in order, each with its type: a text is a {@code String}, a whole number a {@code Long}, a boolean a
 * {@code Boolean}, a name the value it holds (as a query gave it), and a setting that is not set is {@code null}.
 * Where a text needs the value, it is written as text: a number in decimal, a boolean {@code true} or {@code false};
 * a {@code null} there fails the step.
 * <p>
 * A function that throws fails the step it is in. The step's message names the provider and the function and the
 * class of what was thrown, never its message or a value, since they may hold a secret.
 */
@FunctionalInterface
public interface ValueFunction {

    /**
     * The value of the function for its arguments.
     *
     * @param arguments the values of the arguments, in order; an unmodifiable list, which may hold {@code null}
     * @return the value, or {@code null}
     */
    Object apply(List<Object> arguments);
}
