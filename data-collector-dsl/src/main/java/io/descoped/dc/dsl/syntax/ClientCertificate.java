package io.descoped.dc.dsl.syntax;

/**
 * <code>client certificate "bundle"</code> in an <code>oauth</code> login: the certificate bundle whose
 * key signs for the client.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param bundle the name of the bundle
 */
public record ClientCertificate(Span span, Trivia trivia, StringLiteral bundle) implements OAuthLine {
}
