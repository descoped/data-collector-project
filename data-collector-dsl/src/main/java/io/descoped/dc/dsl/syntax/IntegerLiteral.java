package io.descoped.dc.dsl.syntax;

/**
 * A whole number, which may start with {@code -}: a count, a status code, or a value.
 *
 * @param span    where it is in the text
 * @param written the number as written
 * @param value   the number; 0 when it is too large, which is reported
 */
public record IntegerLiteral(Span span, String written, long value) implements Value, CallArgument {
}
