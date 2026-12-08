package io.descoped.dc.dsl.syntax;

/**
 * <code>select query option value</code>: a step of a journey that chooses an option of a {@code select} element.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param target the selector of the select element
 * @param option the value of the option
 */
public record SelectOption(Span span, Trivia trivia, Query target, Value option) implements JourneyLine {
}
