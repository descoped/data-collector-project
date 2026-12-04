package io.descoped.dc.dsl.syntax;

/**
 * A duration: a whole number and a unit, <code>15s</code>.
 *
 * @param span    where it is in the text
 * @param written the duration as written
 * @param amount  the number
 * @param unit    the unit as written: <code>ms</code>, <code>s</code>, <code>m</code> or <code>h</code>, or another
 * word, which is reported
 */
public record DurationLiteral(Span span, String written, long amount, String unit) implements SyntaxNode {
}
