package io.descoped.dc.dsl.syntax;

/**
 * <code>click query</code>: a step of a journey that clicks an element.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param target the selector of the element
 */
public record Click(Span span, Trivia trivia, Query target) implements JourneyLine {
}
