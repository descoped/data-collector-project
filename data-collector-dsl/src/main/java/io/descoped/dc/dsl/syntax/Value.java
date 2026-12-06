package io.descoped.dc.dsl.syntax;

/**
 * A value: a string, which gives text with the values of its names and calls; a whole number; a boolean; a setting;
 * a secret; or a call of a function.
 */
public sealed interface Value extends SyntaxNode permits StringLiteral, IntegerLiteral, BooleanLiteral, SettingValue,
        SecretValue, CallValue {
}
