package io.descoped.dc.dsl.syntax;

/**
 * Text in a string.
 *
 * @param span    where it is in the text
 * @param written the text as written, with its escapes
 * @param text    the text, with each escape replaced by the character it stands for
 */
public record TextPart(Span span, String written, String text) implements StringPart {
}
