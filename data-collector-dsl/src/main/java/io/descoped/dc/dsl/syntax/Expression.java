package io.descoped.dc.dsl.syntax;

/**
 * An expression, <code>${...}</code>: a value of its own, or a part of a string.
 *
 * @param span    where it is in the text
 * @param written the expression as written, from <code>${</code> to its <code>}</code>
 * @param source  the expression without <code>${</code> and <code>}</code>
 */
public record Expression(Span span, String written, String source) implements Value, StringPart {
}
