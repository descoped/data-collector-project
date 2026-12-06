package io.descoped.dc.dsl.syntax;

/**
 * <code>parameter name = value</code>: a parameter of the specification and its default, which a task may replace.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the parameter
 * @param value  the default
 */
public record Parameter(Span span, Trivia trivia, Name name, Value value) implements Header {
}
