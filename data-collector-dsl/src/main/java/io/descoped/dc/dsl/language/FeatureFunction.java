package io.descoped.dc.dsl.language;

import java.util.List;
import java.util.Objects;

/**
 * A function a feature of functions gives: a text calls it as {@code provider.function(argument, ...)}.
 *
 * @param name      the name of the function
 * @param meaning   what it does, in one sentence
 * @param arguments its arguments, in order
 * @param gives     what it gives, and with which type, in one sentence
 */
public record FeatureFunction(String name, String meaning, List<Argument> arguments, String gives) {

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
     * @param name      the name
     * @param meaning   what it does
     * @param arguments its arguments
     * @param gives     what it gives
     */
    public FeatureFunction {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(meaning, "meaning");
        arguments = List.copyOf(arguments);
        Objects.requireNonNull(gives, "gives");
    }
}
