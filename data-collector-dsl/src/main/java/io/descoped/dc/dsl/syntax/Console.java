package io.descoped.dc.dsl.syntax;

/**
 * <code>console</code>: log the variables and the answer.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 */
public record Console(Span span, Trivia trivia) implements Step {
}
