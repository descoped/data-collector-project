package io.descoped.dc.api.node;

import io.descoped.dc.api.node.builder.JwtClaims;
import io.descoped.dc.api.node.builder.JwtHeaderClaims;

/**
 * An identity that signs a JWT.
 *
 * @param id           the identity's id
 * @param headerClaims the claims of the JWT's header
 * @param claims       the claims of the JWT's body
 */
public record JwtIdentity(String id, JwtHeaderClaims headerClaims, JwtClaims claims) implements Identity {
}
