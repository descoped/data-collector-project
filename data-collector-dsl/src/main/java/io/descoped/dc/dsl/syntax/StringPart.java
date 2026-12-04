package io.descoped.dc.dsl.syntax;

/**
 * A part of a string: text or an expression.
 */
public sealed interface StringPart extends SyntaxNode permits TextPart, Expression {
}
