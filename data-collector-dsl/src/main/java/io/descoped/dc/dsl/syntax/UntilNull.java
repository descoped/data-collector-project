package io.descoped.dc.dsl.syntax;

/**
 * <code>until variable is null</code>: the loop ends when the variable is null.
 *
 * @param span     where it is in the text
 * @param trivia   the comments and blank lines around it
 * @param variable the variable
 */
public record UntilNull(Span span, Trivia trivia, Name variable) implements PaginateLine {
}
