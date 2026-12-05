package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>call function(name = query, name, ...)</code>, the arguments optional: run a function, giving each of its
 * parameters.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param function  the name of the function
 * @param arguments the arguments, in order
 */
public record Call(Span span, Trivia trivia, Name function, List<Argument> arguments)
        implements Step {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span      where it is in the text
     * @param trivia    the comments and blank lines around it
     * @param function  the name of the function
     * @param arguments the arguments, in order
     */
    public Call {
        arguments = List.copyOf(arguments);
    }
}
