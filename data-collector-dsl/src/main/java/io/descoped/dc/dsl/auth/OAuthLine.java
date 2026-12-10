package io.descoped.dc.dsl.auth;

import io.descoped.dc.dsl.syntax.Statement;


/**
 * A line of an <code>oauth</code> login.
 */
public sealed interface OAuthLine extends Statement permits Issuer, ClientId, ClientProof, Grant, Redirect, Scope,
        Level, Resource, Claim, Audience, Bind, Profile, LoginOrigin {
}
