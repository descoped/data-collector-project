package io.descoped.dc.dsl.syntax;

/**
 * A value: a string, which gives text; an expression, which gives a value of any type; a whole number; or a boolean.
 */
public sealed interface Value extends SyntaxNode permits StringLiteral, Expression, IntegerLiteral, BooleanLiteral {
}
