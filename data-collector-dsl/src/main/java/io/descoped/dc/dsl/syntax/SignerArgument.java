package io.descoped.dc.dsl.syntax;

/**
 * <code>name = argument</code> of a signer, the argument a name, a raw literal, a whole number, <code>true</code>,
 * <code>false</code> or a setting; or <code>name</code> alone, which gives the argument the value of the same name.
 *
 * @param span  where it is in the text
 * @param name  the name of the argument
 * @param value the value, or {@code null} for a name alone
 */
public record SignerArgument(Span span, Name name, CallArgument value) implements SyntaxNode {
}
