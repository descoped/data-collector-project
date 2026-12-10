package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Span;
import io.descoped.dc.dsl.syntax.StringLiteral;
import io.descoped.dc.dsl.syntax.Trivia;


/**
 * How the client of an <code>oauth</code> login proves itself: <code>client certificate "bundle"</code>,
 * <code>client key "name"</code>, <code>client secret "name"</code> or <code>client tls "bundle"</code>.
 *
 * @param span   where it is in the text
 * @param trivia the comments and blank lines around it
 * @param kind   the proof, the word after <code>client</code>
 * @param name   the name of the certificate bundle or of the secret
 */
public record ClientProof(Span span, Trivia trivia, ProofKind kind, StringLiteral name) implements OAuthLine {
}
