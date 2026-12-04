package io.descoped.dc.dsl.syntax;

/**
 * A name or a word, as written.
 *
 * @param span where it is in the text
 * @param text the name
 */
public record Name(Span span, String text) implements SyntaxNode {
}
