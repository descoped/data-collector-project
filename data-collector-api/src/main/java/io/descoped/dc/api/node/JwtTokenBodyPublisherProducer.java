package io.descoped.dc.api.node;

/**
 * A producer of a request body made from a JWT signed by an identity.
 *
 * @param identity the identity that signs the JWT
 * @param bindTo   the name of the variable the signed JWT is bound to when {@code token} is evaluated
 * @param token    the template that gives the body
 */
public record JwtTokenBodyPublisherProducer(Identity identity, String bindTo, Template token)
        implements IdentityTokenBodyPublisherProducer {
}
