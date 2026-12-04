package io.descoped.dc.dsl.syntax;

/**
 * <code>name = value</code> in the <code>with</code> block of a store.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param name   the name
 * @param value  the value
 */
public record StateEntry(Span span, Trivia trivia, Name name, Value value) implements Statement {
}
