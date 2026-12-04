package io.descoped.dc.dsl.syntax;

/**
 * <code>sign identity as name</code> in a body: sign a JWT with the identity and bind it to the name.
 *
 * @param span     where it is in the text
 * @param identity the name of the identity
 * @param variable the name the token is bound to
 */
public record Sign(Span span, Name identity, Name variable) implements SyntaxNode {
}
