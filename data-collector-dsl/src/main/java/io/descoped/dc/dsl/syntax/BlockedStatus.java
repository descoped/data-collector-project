package io.descoped.dc.dsl.syntax;

/**
 * <code>blocked when status code</code>, in a <code>limits</code> block: a status that means the host has blocked dc.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param status the status code
 */
public record BlockedStatus(Span span, Trivia trivia, IntegerLiteral status) implements LimitLine {
}
