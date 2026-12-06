package io.descoped.dc.dsl.syntax;

/**
 * A part of a string: text, or a name or a call (a placeholder).
 */
public sealed interface StringPart extends SyntaxNode permits TextPart, Placeholder {
}
