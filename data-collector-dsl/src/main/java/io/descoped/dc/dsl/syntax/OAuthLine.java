package io.descoped.dc.dsl.syntax;

/**
 * A line of an <code>oauth</code> login.
 */
public sealed interface OAuthLine extends Statement permits Issuer, ClientId, ClientProof, Grant, Scope, Resource,
        Claim, Bind, Profile, LoginOrigin {
}
