package io.descoped.dc.dsl.syntax;

import java.util.List;

/**
 * <code>call function(name = query, ...) require name, ...</code>, the arguments and the <code>require</code> optional:
 * run a function.
 *
 * @param span      where it is in the text
 * @param trivia    the comments and blank lines around it
 * @param function  the name of the function
 * @param arguments the arguments, in order
 * @param require   the variables that must have a value, in order
 */
public record Call(Span span, Trivia trivia, Name function, List<Argument> arguments, List<Name> require)
        implements Step {

    /**
     * Creates the node; the lists are copied.
     *
     * @param span      where it is in the text
     * @param trivia    the comments and blank lines around it
     * @param function  the name of the function
     * @param arguments the arguments, in order
     * @param require   the variables that must have a value, in order
     */
    public Call {
        arguments = List.copyOf(arguments);
        require = List.copyOf(require);
    }
}
