package io.descoped.dc.dsl.syntax;

/**
 * An argument of a call: a name, a text in quotes (a raw literal), a whole number, <code>true</code>,
 * <code>false</code> or a setting. Never another call.
 */
public sealed interface CallArgument extends SyntaxNode permits Name, RawLiteral, IntegerLiteral, BooleanLiteral,
        SettingValue {
}
