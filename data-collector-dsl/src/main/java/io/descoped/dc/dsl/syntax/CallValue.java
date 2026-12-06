package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>provider.function(argument, ...)</code>: a call of a function a deployment gives, as a value or in a string.
 *
 * @param span      where it is in the text
 * @param provider  the name of the provider
 * @param function  the name of the function
 * @param arguments the arguments, in order
 */
public record CallValue(Span span, Name provider, Name function, List<CallArgument> arguments) implements Value {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span      where it is in the text
     * @param provider  the name of the provider
     * @param function  the name of the function
     * @param arguments the arguments, in order
     */
    public CallValue {
        arguments = List.copyOf(arguments);
    }
}
