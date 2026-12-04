package io.descoped.dc.dsl.syntax;

/**
 * A value: a string, which gives text, or an expression, which gives a value of any type.
 */
public sealed interface Value extends SyntaxNode permits StringLiteral, Expression {
}
