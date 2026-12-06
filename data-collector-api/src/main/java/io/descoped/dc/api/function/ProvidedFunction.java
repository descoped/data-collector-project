package io.descoped.dc.api.function;

import java.util.List;
import java.util.Objects;

/**
 * A function of a {@link FunctionProvider}: what it does, its arguments, what it gives, and its code. What it says of
 * itself describes the function; a call that gives another number of arguments
 * than it has is refused before a run.
 *
 * @param meaning   what the function does, in one sentence
 * @param arguments its arguments, in order
 * @param gives     what it gives, and with which type, in one sentence
 * @param code      the function itself
 */
public record ProvidedFunction(String meaning, List<Argument> arguments, String gives, ValueFunction code) {

    /**
     * An argument of a function.
     *
     * @param name    the name of the argument, for people
     * @param type    its type: {@code text}, {@code whole number}, {@code boolean} or {@code any}
     * @param meaning what it is, in one sentence
     */
    public record Argument(String name, String type, String meaning) {

        /**
         * Creates the argument.
         *
         * @param name    the name
         * @param type    the type
         * @param meaning the meaning
         * @throws NullPointerException if any of them is {@code null}
         */
        public Argument {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(meaning, "meaning");
        }
    }

    /**
     * Creates the function; the list is copied.
     *
     * @param meaning   what it does
     * @param arguments its arguments
     * @param gives     what it gives
     * @param code      the function itself
     * @throws NullPointerException if any of them is {@code null}, or the list holds {@code null}
     */
    public ProvidedFunction {
        Objects.requireNonNull(meaning, "meaning");
        arguments = List.copyOf(arguments);
        Objects.requireNonNull(gives, "gives");
        Objects.requireNonNull(code, "code");
    }
}
