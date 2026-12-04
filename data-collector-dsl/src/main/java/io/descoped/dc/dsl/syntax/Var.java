package io.descoped.dc.dsl.syntax;

/**
 * <code>var name = value</code>, or <code>var name</code>: a variable and its start value.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name of the variable
 * @param value  the start value, or {@code null} when the line has none
 */
public record Var(Span span, Trivia trivia, Name name, Value value) implements Header {
}
