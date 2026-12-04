package io.descoped.dc.dsl.syntax;

/**
 * A line of an identity.
 */
public sealed interface JwtLine extends Statement permits Bundle, Issuer, Audience, Scope, TimeToLive, Claim {
}
